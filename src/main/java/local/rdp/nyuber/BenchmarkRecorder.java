package local.rdp.nyuber;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Records ETL phase timings and writes human-readable Markdown plus machine-readable JSON.
 *
 * <p>Reports include {@link SystemInfoCollector} environment data (CPU, RAM, OS, JDK) without PII
 * so results can be compared across machines and shared safely.
 */
public final class BenchmarkRecorder {

  private final JSONObject report = new JSONObject();

  public BenchmarkRecorder() {
    report.put("started_at", Instant.now().toString());
    report.put("phases", new JSONArray());
    report.put("environment", SystemInfoCollector.collect());
  }

  /** Attach RDP-specific runtime facts after native library loads. */
  public void setRdpRuntime(int abiVersion, String nativeClassifier) {
    JSONObject rdp = new JSONObject();
    rdp.put("abi_version", abiVersion);
    rdp.put("native_classifier", nativeClassifier);
    rdp.put("maven_version", "0.3.5");
    report.put("rdp", rdp);
  }

  /**
   * Record one pipeline phase.
   *
   * @param name phase identifier (e.g. {@code fhvhv_gb_clean})
   * @param inputBytes total bytes read from source files
   * @param outputBytes bytes written to sink Parquet
   * @param durationMs wall-clock milliseconds for the native call
   * @param details optional JSON metadata (file counts, corridor name, etc.)
   */
  public void recordPhase(
      String name,
      long inputBytes,
      long outputBytes,
      long durationMs,
      JSONObject details) {
    JSONObject phase = new JSONObject();
    phase.put("name", name);
    phase.put("input_bytes", inputBytes);
    phase.put("input_gb", round(inputBytes / 1_073_741_824.0));
    phase.put("output_bytes", outputBytes);
    phase.put("output_mb", round(outputBytes / 1_048_576.0));
    phase.put("duration_ms", durationMs);
    phase.put("duration_sec", round(durationMs / 1000.0));
    if (durationMs > 0 && inputBytes > 0) {
      phase.put("throughput_mb_per_sec", round((inputBytes / 1_048_576.0) / (durationMs / 1000.0)));
    }
    if (details != null) {
      phase.put("details", details);
    }
    report.getJSONArray("phases").put(phase);
  }

  /** Write JSON report (for tooling) and Markdown report (for humans). */
  public void write(Path jsonFile, Path markdownFile) throws IOException {
    report.put("finished_at", Instant.now().toString());
    Files.createDirectories(jsonFile.getParent());
    Files.writeString(jsonFile, report.toString(2), StandardCharsets.UTF_8);
    Files.writeString(markdownFile, toMarkdown(), StandardCharsets.UTF_8);
  }

  public JSONObject report() {
    return report;
  }

  /** Render benchmark as GitHub-flavored Markdown. */
  public String toMarkdown() {
    StringBuilder md = new StringBuilder();
    md.append("# RDP NYC Uber ML Cookbook — Benchmark Report\n\n");
    md.append("> Generated ").append(report.optString("finished_at", Instant.now().toString()));
    md.append(". Contains **no PII** — only aggregate throughput and host specs.\n\n");

    md.append("## Environment\n\n");
    md.append("| Property | Value |\n");
    md.append("|----------|-------|\n");
    JSONObject env = report.getJSONObject("environment");
    appendRow(md, "OS", env.optString("os_name") + " " + env.optString("os_version"));
    appendRow(md, "Architecture", env.optString("os_arch"));
    appendRow(md, "CPU model", env.optString("cpu_model"));
    appendRow(md, "Logical processors", String.valueOf(env.optInt("cpu_logical_processors")));
    appendRow(md, "RAM (total)", env.optDouble("ram_total_gb") + " GB");
    appendRow(md, "RAM (free at start)", env.optDouble("ram_free_gb") + " GB");
    appendRow(md, "JVM max heap", env.optDouble("jvm_max_heap_gb") + " GB");
    appendRow(md, "Java version", env.optString("java_version"));
    appendRow(md, "Java vendor", env.optString("java_vendor"));
    appendRow(md, "JVM flags", env.optString("jvm_flags"));

    if (report.has("rdp")) {
      JSONObject rdp = report.getJSONObject("rdp");
      md.append("\n## RDP runtime\n\n");
      md.append("| Property | Value |\n");
      md.append("|----------|-------|\n");
      appendRow(md, "Maven version", rdp.optString("maven_version"));
      appendRow(md, "FFI ABI version", String.valueOf(rdp.optInt("abi_version")));
      appendRow(md, "Native classifier", rdp.optString("native_classifier"));
      appendRow(md, "Java API JAR", "rust-data-processing-jvm");
      appendRow(md, "Native JAR", "rdp-jvm-sys");
    }

    md.append("\n## Pipeline phases\n\n");
    md.append(
        "| Phase | Input | Output | Duration | Throughput |\n"
            + "|-------|-------|--------|----------|------------|\n");

    JSONArray phases = report.getJSONArray("phases");
    double totalInputGb = 0;
    double totalSec = 0;
    for (int i = 0; i < phases.length(); i++) {
      JSONObject p = phases.getJSONObject(i);
      totalInputGb += p.optDouble("input_gb");
      totalSec += p.optDouble("duration_sec");
      md.append("| ")
          .append(p.optString("name"))
          .append(" | ")
          .append(String.format("%.3f GB", p.optDouble("input_gb")))
          .append(" | ")
          .append(String.format("%.1f MB", p.optDouble("output_mb")))
          .append(" | ")
          .append(String.format("%.2f s", p.optDouble("duration_sec")))
          .append(" | ");
      if (p.has("throughput_mb_per_sec")) {
        md.append(String.format("%.2f MB/s", p.optDouble("throughput_mb_per_sec")));
      } else {
        md.append("—");
      }
      md.append(" |\n");
    }

    md.append("\n## Summary\n\n");
    md.append("- **Total input processed:** ").append(String.format("%.3f GB", totalInputGb)).append("\n");
    md.append("- **Total wall time:** ").append(String.format("%.2f s", totalSec)).append("\n");
    md.append("- **Engine:** Rust core via Panama FFI (`rdp_run_pipeline_json`); Java orchestrates only.\n");
    md.append("- **Data:** Public NYC TLC FHVHV trips only — Phase 1 clean + Phase 2 airport→Manhattan ML (no row-level export in this report).\n");

    md.append("\n## What this demonstrates\n\n");
    md.append(
        "1. **GB-scale ingest** — multi-file Parquet read, SQL clean, Parquet sink without shipping rows as JSON through the JVM.\n");
    md.append(
        "2. **ML feature pipeline** — NYC airport→Manhattan trip filter, duration features, train/test split on cleaned FHVHV.\n");
    md.append(
        "3. **No Rust install** — native code loads from Maven Central `rdp-jvm-sys` classifier JAR on the classpath.\n");

    return md.toString();
  }

  private static void appendRow(StringBuilder md, String key, String value) {
    md.append("| ").append(key).append(" | ").append(value.replace("|", "\\|")).append(" |\n");
  }

  private static double round(double v) {
    return Math.round(v * 1000.0) / 1000.0;
  }
}
