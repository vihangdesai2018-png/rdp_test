package local.rdp.nyuber;

import io.github.scorpio_datalake.rust_data_processing.ffi.RdpNativeJson;
import io.github.scorpio_datalake.rust_data_processing.scenario.PytestMirrorAssertions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * GB-scale NYC TLC FHVHV ETL + airport→Manhattan trip-duration ML pipeline using RDP Java only.
 *
 * <p>Data layout (isolated under {@code data/uber/}):
 *
 * <ul>
 *   <li>{@code raw/fhvhv/} — NYC TLC FHVHV Parquet (Uber/Lyft rides, GB-scale public data)
 *   <li>{@code processed/} — cleaned Parquet + ML feature Parquet
 *   <li>{@code ml/train|test/} — ML-ready Parquet for NYC airport trip duration prediction
 *   <li>{@code benchmark/} — throughput report (JSON + Markdown, no PII)
 *   <li>{@code config/discovered_*.schema.json} — schemas inferred at runtime ({@link SchemaDiscoverer})
 * </ul>
 */
public final class NycUberEtl {

  private static final String NATIVE_CLASSIFIER =
      System.getProperty("rdp.jvm.native.classifier", "windows-x86_64");

  private static final double MIN_BENCHMARK_INPUT_GB =
      Double.parseDouble(System.getProperty("rdp.benchmark.min.gb", "2.0"));

  private NycUberEtl() {}

  public static void main(String[] args) throws Throwable {
    UberPaths.projectRoot();
    EtlResourcePolicy.logActiveSettings();
    OutputFormat outputFormat = OutputFormat.fromSystemProperty();
    System.out.println("Output format: " + outputFormat.name().toLowerCase());
    if (MIN_BENCHMARK_INPUT_GB > 0) {
      System.out.println("Benchmark minimum FHVHV input: " + MIN_BENCHMARK_INPUT_GB + " GB");
    }
    Files.createDirectories(UberPaths.processedDir());
    Files.createDirectories(UberPaths.mlTrainDir());
    Files.createDirectories(UberPaths.mlTestDir());
    Files.createDirectories(UberPaths.benchmarkDir());
    Files.createDirectories(UberPaths.configDir());

    BenchmarkRecorder bench = new BenchmarkRecorder();

    try (RdpSession session = new RdpSession()) {
      int abi = RdpNativeJson.invokeAbiVersion(session.linker(), session.lookup());
      bench.setRdpRuntime(abi, NATIVE_CLASSIFIER);
      System.out.println("RDP ABI version: " + abi);

      Path cleanSink = runFhvhvGbBenchmark(session, bench);
      System.out.println("FHVHV raw total processed in Phase 1 (see benchmark report for GB).");

      runNycMlPipeline(session, bench, outputFormat, cleanSink);
    }

    Path jsonReport = UberPaths.benchmarkDir().resolve("etl_benchmark.json");
    Path mdReport = UberPaths.benchmarkDir().resolve("etl_benchmark.md");
    bench.write(jsonReport, mdReport);
    System.out.println();
    System.out.println("Benchmark JSON:  " + UberPaths.toRepoRelative(jsonReport));
    System.out.println("Benchmark report: " + UberPaths.toRepoRelative(mdReport));
  }

  /** Phase 1 — ingest FHVHV Parquet, clean invalid trips, write compressed Parquet. */
  private static Path runFhvhvGbBenchmark(RdpSession session, BenchmarkRecorder bench)
      throws Throwable {
    List<Path> files = listParquet(UberPaths.fhvhvRawDir());
    if (files.isEmpty()) {
      throw new IllegalStateException(
          "No FHVHV Parquet in data/uber/raw/fhvhv/. Run: .\\scripts\\download_uber_data.ps1");
    }

    int totalListed = files.size();
    files = EtlResourcePolicy.applyFileCap(files);
    if (files.size() < totalListed) {
      System.out.println(
          "Processing " + files.size() + " of " + totalListed + " FHVHV files (rdp.etl.max.input.files cap).");
    }

    long inputBytes = files.stream().mapToLong(NycUberEtl::fileSize).sum();
    enforceMinimumBenchmarkInput(inputBytes, files.size());

    if (EtlResourcePolicy.sequentialInputFiles()) {
      return runFhvhvSequentialClean(session, bench, files, inputBytes);
    }

    JSONArray paths = new JSONArray();
    for (Path p : files) {
      paths.put(p.toAbsolutePath().normalize().toString());
    }

    System.out.println();
    System.out.println("=== Schema discovery: raw FHVHV Parquet ===");
    SchemaDiscoverer.DiscoveredSchema discovered = SchemaDiscoverer.discoverFhvhv(session, files);
    String sql = SchemaDiscoverer.buildFhvhvCleanSql(discovered);

    Path sink = UberPaths.processedDir().resolve("fhvhv_clean.parquet");
    String pipelineJson =
        PipelineBuilder.parquetCleanPipeline(paths, discovered.ingestSchema(), sql, sink);

    System.out.println();
    System.out.println("=== Phase 1: GB FHVHV clean (RDP pipeline) ===");
    System.out.println("Input files: " + files.size());

    long t0 = System.currentTimeMillis();
    JSONObject root =
        RdpNativeJson.invokeRunPipelineJson(
            session.linker(), session.lookup(), session.arena(), pipelineJson);
    long duration = System.currentTimeMillis() - t0;

    PytestMirrorAssertions.assertEnvelopeOk(root);
    long outputBytes = Files.size(sink);

    JSONObject details = new JSONObject();
    details.put("input_files", files.size());
    details.put("output", UberPaths.toRepoRelative(sink));
    details.put("discovered_schema", UberPaths.toRepoRelative(discovered.savedPath()));

    bench.recordPhase("fhvhv_gb_clean", inputBytes, outputBytes, duration, details);
    System.out.println(
        "Cleaned Parquet: "
            + sink
            + " ("
            + String.format("%.1f MB", outputBytes / 1_048_576.0)
            + ", "
            + duration
            + " ms)");

    return sink;
  }

  /**
   * Low-impact Phase 1: clean each raw file in a separate pipeline, then merge parts. Lowers peak
   * memory versus ingesting all paths at once.
   */
  private static Path runFhvhvSequentialClean(
      RdpSession session, BenchmarkRecorder bench, List<Path> files, long inputBytes)
      throws Throwable {
    System.out.println();
    System.out.println("=== Schema discovery: raw FHVHV Parquet ===");
    SchemaDiscoverer.DiscoveredSchema discovered =
        SchemaDiscoverer.discoverFhvhv(session, List.of(files.getFirst()));
    String sql = SchemaDiscoverer.buildFhvhvCleanSql(discovered);

    Path partsDir = UberPaths.processedDir().resolve("_fhvhv_parts");
    Files.createDirectories(partsDir);
    cleanParquetParts(partsDir);

    System.out.println();
    System.out.println("=== Phase 1: FHVHV clean (sequential, one file per pipeline) ===");
    System.out.println("Input files: " + files.size());

    long t0 = System.currentTimeMillis();
    List<Path> parts = new ArrayList<>();
    for (int i = 0; i < files.size(); i++) {
      Path file = files.get(i);
      Path part = partsDir.resolve(String.format("part_%03d.parquet", i));
      JSONArray onePath =
          new JSONArray().put(file.toAbsolutePath().normalize().toString());
      JSONObject root =
          RdpNativeJson.invokeRunPipelineJson(
              session.linker(),
              session.lookup(),
              session.arena(),
              PipelineBuilder.parquetCleanPipeline(
                  onePath, discovered.ingestSchema(), sql, part));
      PytestMirrorAssertions.assertEnvelopeOk(root);
      parts.add(part);
      System.out.println(
          "  "
              + file.getFileName()
              + " -> "
              + UberPaths.toRepoRelative(part)
              + " ("
              + String.format("%.1f MB", Files.size(part) / 1_048_576.0)
              + ")");
    }

    Path sink = UberPaths.processedDir().resolve("fhvhv_clean.parquet");
    JSONObject mergeSchema = SchemaDiscoverer.buildCleanFhvhvIngestSchema(discovered);
    JSONArray mergePaths = new JSONArray();
    for (Path part : parts) {
      mergePaths.put(part.toAbsolutePath().normalize().toString());
    }
    JSONObject mergeRoot =
        RdpNativeJson.invokeRunPipelineJson(
            session.linker(),
            session.lookup(),
            session.arena(),
            PipelineBuilder.parquetCleanPipeline(
                mergePaths, mergeSchema, "SELECT * FROM df", sink));
    PytestMirrorAssertions.assertEnvelopeOk(mergeRoot);

    long duration = System.currentTimeMillis() - t0;
    long outputBytes = Files.size(sink);

    JSONObject details = new JSONObject();
    details.put("input_files", files.size());
    details.put("sequential", true);
    details.put("output", UberPaths.toRepoRelative(sink));
    details.put("discovered_schema", UberPaths.toRepoRelative(discovered.savedPath()));

    bench.recordPhase("fhvhv_gb_clean", inputBytes, outputBytes, duration, details);
    System.out.println(
        "Merged clean Parquet: "
            + sink
            + " ("
            + String.format("%.1f MB", outputBytes / 1_048_576.0)
            + ", "
            + duration
            + " ms total)");

    return sink;
  }

  private static void cleanParquetParts(Path partsDir) throws IOException {
    if (!Files.isDirectory(partsDir)) {
      return;
    }
    try (Stream<Path> s = Files.list(partsDir)) {
      for (Path p : s.toList()) {
        if (p.toString().endsWith(".parquet")) {
          Files.deleteIfExists(p);
        }
      }
    }
  }

  /**
   * Phase 2 — NYC airport → Manhattan ML features + train/test split on cleaned FHVHV Parquet.
   *
   * <p>Label column: {@code trip_time} (seconds). Split: even/odd {@code PULocationID}.
   */
  private static void runNycMlPipeline(
      RdpSession session, BenchmarkRecorder bench, OutputFormat outputFormat, Path cleanSink)
      throws Throwable {
    if (!Files.isRegularFile(cleanSink)) {
      throw new IllegalStateException("Phase 1 output missing: " + cleanSink);
    }

    JSONObject zones = UberPaths.readNycZones();
    long inputBytes = Files.size(cleanSink);

    System.out.println();
    System.out.println("=== Schema discovery: cleaned FHVHV Parquet ===");
    SchemaDiscoverer.DiscoveredSchema cleanSchema =
        SchemaDiscoverer.discoverCleanFhvhv(session, cleanSink);
    String featureSql = SchemaDiscoverer.buildNycMlFeatureSql(cleanSchema, zones);
    JSONObject featureOutputSchema = SchemaDiscoverer.buildNycMlOutputSchema(cleanSchema);

    Path features = UberPaths.processedDir().resolve("nyc_airport_trip_features.parquet");
    JSONArray cleanPath = new JSONArray().put(cleanSink.toAbsolutePath().normalize().toString());

    long t0 = System.currentTimeMillis();
    JSONObject featureRoot =
        RdpNativeJson.invokeRunPipelineJson(
            session.linker(),
            session.lookup(),
            session.arena(),
            PipelineBuilder.parquetCleanPipeline(
                cleanPath, cleanSchema.ingestSchema(), featureSql.trim(), features));
    long featureMs = System.currentTimeMillis() - t0;
    PytestMirrorAssertions.assertEnvelopeOk(featureRoot);
    long featureOut = Files.size(features);

    bench.recordPhase(
        "nyc_airport_trip_features",
        inputBytes,
        featureOut,
        featureMs,
        new JSONObject()
            .put("corridor", "nyc_airport_to_manhattan")
            .put("discovered_schema", UberPaths.toRepoRelative(cleanSchema.savedPath())));

    System.out.println();
    System.out.println("=== Phase 2: NYC airport → Manhattan ML features ===");

    String trainSql = "SELECT * FROM df WHERE PULocationID % 2 = 0";
    String testSql = "SELECT * FROM df WHERE PULocationID % 2 = 1";

    Path trainSink = UberPaths.mlTrainDir().resolve("nyc_trip_duration_train.parquet");
    Path testSink = UberPaths.mlTestDir().resolve("nyc_trip_duration_test.parquet");

    JSONArray featurePath = new JSONArray().put(features.toAbsolutePath().normalize().toString());

    long t1 = System.currentTimeMillis();
    JSONObject trainRoot =
        RdpNativeJson.invokeRunPipelineJson(
            session.linker(),
            session.lookup(),
            session.arena(),
            PipelineBuilder.parquetCleanPipeline(
                featurePath, featureOutputSchema, trainSql, trainSink));
    PytestMirrorAssertions.assertEnvelopeOk(trainRoot);
    long trainMs = System.currentTimeMillis() - t1;

    long t2 = System.currentTimeMillis();
    JSONObject testRoot =
        RdpNativeJson.invokeRunPipelineJson(
            session.linker(),
            session.lookup(),
            session.arena(),
            PipelineBuilder.parquetCleanPipeline(
                featurePath, featureOutputSchema, testSql, testSink));
    PytestMirrorAssertions.assertEnvelopeOk(testRoot);
    long testMs = System.currentTimeMillis() - t2;

    bench.recordPhase(
        "nyc_ml_train_split",
        featureOut,
        Files.size(trainSink),
        trainMs,
        new JSONObject().put("split", "even_PULocationID"));
    bench.recordPhase(
        "nyc_ml_test_split",
        featureOut,
        Files.size(testSink),
        testMs,
        new JSONObject().put("split", "odd_PULocationID"));

    System.out.println("Train (parquet): " + trainSink);
    System.out.println("Test (parquet):  " + testSink);

    if (outputFormat == OutputFormat.CSV) {
      Path featuresCsv = UberPaths.processedDir().resolve("nyc_airport_trip_features.csv");
      Path trainCsv = UberPaths.mlTrainDir().resolve("nyc_trip_duration_train.csv");
      Path testCsv = UberPaths.mlTestDir().resolve("nyc_trip_duration_test.csv");
      ParquetToCsvExporter.export(session, features, featuresCsv, featureOutputSchema);
      ParquetToCsvExporter.export(session, trainSink, trainCsv, featureOutputSchema);
      ParquetToCsvExporter.export(session, testSink, testCsv, featureOutputSchema);
      System.out.println("Train (csv):     " + trainCsv);
      System.out.println("Test (csv):      " + testCsv);
      System.out.println("Features (csv):  " + featuresCsv);
    }
  }

  private static void enforceMinimumBenchmarkInput(long inputBytes, int fileCount) {
    if (MIN_BENCHMARK_INPUT_GB <= 0) {
      return;
    }
    double inputGb = inputBytes / 1_073_741_824.0;
    if (inputGb >= MIN_BENCHMARK_INPUT_GB) {
      return;
    }
    throw new IllegalStateException(
        String.format(
            "FHVHV raw input is %.2f GB (%d files) - benchmark requires at least %.2f GB.%n"
                + "Run: .\\scripts\\download_uber_data.ps1 -MinInputGb %.1f%n"
                + "Or smoke-test with: -Drdp.benchmark.min.gb=0",
            inputGb, fileCount, MIN_BENCHMARK_INPUT_GB, MIN_BENCHMARK_INPUT_GB));
  }

  private static List<Path> listParquet(Path dir) throws IOException {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    List<Path> out = new ArrayList<>();
    try (Stream<Path> s = Files.list(dir)) {
      s.filter(p -> p.toString().endsWith(".parquet")).sorted(Comparator.naturalOrder()).forEach(out::add);
    }
    return out;
  }

  private static long fileSize(Path p) {
    try {
      return Files.size(p);
    } catch (IOException e) {
      return 0;
    }
  }
}
