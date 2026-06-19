package local.rdp.nyuber;

import java.nio.file.Path;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Builds {@code rdp_run_pipeline_json} payloads consumed by the Rust engine.
 *
 * <p>RDP executes ingest → Polars SQL → Parquet sink entirely in native code. Java only constructs
 * the JSON spec and passes it through {@link
 * io.github.scorpio_datalake.rust_data_processing.ffi.RdpNativeJson#invokeRunPipelineJson}.
 *
 * @see <a href="https://github.com/scorpio-datalake/rust-data-processing/blob/main/docs/java/EXAMPLES.md">RDP Java examples</a>
 */
public final class PipelineBuilder {

  private PipelineBuilder() {}

  /**
   * Multi-file Parquet ingest with SQL transform and Parquet sink.
   *
   * @param sourcePaths absolute paths to input Parquet files
   * @param schema serde schema JSON ({@code fields: [{name, data_type}]})
   * @param sql Polars SQL applied to the ingested dataframe alias {@code df}
   * @param sinkPath output Parquet path
   */
  public static String parquetCleanPipeline(
      JSONArray sourcePaths, JSONObject schema, String sql, Path sinkPath) {
    JSONObject pipeline = new JSONObject();
    pipeline.put("pipeline_spec_version", 1);

    JSONObject sources = new JSONObject();
    sources.put("paths", sourcePaths);
    sources.put("schema", schema);
    sources.put("options", new JSONObject().put("format", "parquet"));
    pipeline.put("sources", sources);
    pipeline.put("transform", new JSONObject().put("sql", sql));
    pipeline.put(
        "sinks", new JSONArray().put(new JSONObject().put("kind", "parquet_file").put("path", sinkPath.toString())));
    return pipeline.toString();
  }

  /** Same as {@link #parquetCleanPipeline} but sources are CSV files. */
  public static String csvCleanPipeline(
      JSONArray sourcePaths, JSONObject schema, String sql, Path sinkPath) {
    JSONObject pipeline = new JSONObject();
    pipeline.put("pipeline_spec_version", 1);

    JSONObject sources = new JSONObject();
    sources.put("paths", sourcePaths);
    sources.put("schema", schema);
    sources.put("options", new JSONObject().put("format", "csv"));
    pipeline.put("sources", sources);
    pipeline.put("transform", new JSONObject().put("sql", sql));
    pipeline.put(
        "sinks", new JSONArray().put(new JSONObject().put("kind", "parquet_file").put("path", sinkPath.toString())));
    return pipeline.toString();
  }

  /** Escape Windows backslashes when embedding paths in JSON strings. */
  public static String jsonPath(Path path) {
    return path.toAbsolutePath().normalize().toString().replace("\\", "\\\\");
  }
}
