package local.rdp.nyuber;

import io.github.scorpio_datalake.rust_data_processing.ffi.RdpNativeJson;
import io.github.scorpio_datalake.rust_data_processing.scenario.PytestMirrorAssertions;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Export a Parquet file to CSV using RDP batch reads (no extra Java Parquet libraries).
 *
 * <p>RDP 0.3.5 pipeline sinks support {@code parquet_file} and {@code xml_file} only — not
 * {@code csv_file}. This helper runs LIMIT/OFFSET SQL batches in Rust, pulls each batch through
 * {@code rdp_ingest_ordered_paths_json} in {@code dataset} mode, and appends UTF-8 CSV rows in
 * Java. Suitable for NYC-scale ML files; not for multi-GB FHVHV output.
 */
public final class ParquetToCsvExporter {

  private static final int BATCH_SIZE = 10_000;

  private ParquetToCsvExporter() {}

  public static void export(
      RdpSession session, Path parquetFile, Path csvFile, JSONObject schema) throws Throwable {
    Files.createDirectories(csvFile.getParent());
    if (Files.exists(csvFile)) {
      Files.delete(csvFile);
    }

    boolean headerWritten = false;
    int offset = 0;
    int totalRows = 0;

    try (BufferedWriter writer = Files.newBufferedWriter(csvFile, StandardCharsets.UTF_8)) {
      while (true) {
        Path batchParquet = Files.createTempFile("rdp_csv_batch_", ".parquet");
        try {
          String sql =
              "SELECT * FROM df LIMIT " + BATCH_SIZE + " OFFSET " + offset;
          JSONArray paths =
              new JSONArray().put(parquetFile.toAbsolutePath().normalize().toString());
          JSONObject root =
              RdpNativeJson.invokeRunPipelineJson(
                  session.linker(),
                  session.lookup(),
                  session.arena(),
                  PipelineBuilder.parquetCleanPipeline(paths, schema, sql, batchParquet));
          PytestMirrorAssertions.assertEnvelopeOk(root);
          int batchRows = root.getJSONObject("interchange").getJSONArray("sink_results").getJSONObject(0).getInt("row_count");
          if (batchRows == 0) {
            break;
          }

          JSONObject payload = new JSONObject();
          payload.put("paths", new JSONArray().put(batchParquet.toAbsolutePath().normalize().toString()));
          payload.put("schema", schema);
          payload.put("options", new JSONObject().put("format", "parquet"));
          payload.put("response", new JSONObject().put("mode", "dataset").put("max_rows", BATCH_SIZE));

          JSONObject ingest =
              RdpNativeJson.invokeIngestOrderedPathsJson(
                  session.linker(), session.lookup(), session.arena(), payload.toString());
          PytestMirrorAssertions.assertEnvelopeOk(ingest);

          JSONObject dataset = ingest.getJSONObject("interchange").getJSONObject("dataset");
          JSONArray fields = dataset.getJSONObject("schema").getJSONArray("fields");
          JSONArray rows = dataset.getJSONArray("rows");

          if (!headerWritten) {
            writeHeader(writer, fields);
            headerWritten = true;
          }
          for (int i = 0; i < rows.length(); i++) {
            writeRow(writer, fields, rows.getJSONArray(i));
          }

          totalRows += rows.length();
          offset += batchRows;
          if (batchRows < BATCH_SIZE) {
            break;
          }
        } finally {
          Files.deleteIfExists(batchParquet);
        }
      }
    }

    if (totalRows == 0) {
      throw new IOException("No rows exported from " + parquetFile);
    }
  }

  private static void writeHeader(BufferedWriter writer, JSONArray fields) throws IOException {
    for (int i = 0; i < fields.length(); i++) {
      if (i > 0) {
        writer.write(',');
      }
      writer.write(fields.getJSONObject(i).getString("name"));
    }
    writer.newLine();
  }

  private static void writeRow(BufferedWriter writer, JSONArray fields, JSONArray row)
      throws IOException {
    for (int i = 0; i < fields.length(); i++) {
      if (i > 0) {
        writer.write(',');
      }
      writer.write(escapeCsv(cellToString(row.get(i))));
    }
    writer.newLine();
  }

  /** RDP serde cells arrive as tagged objects ({@code {"Utf8":"x"}}) or plain scalars. */
  static String cellToString(Object cell) {
    if (cell == null || cell == JSONObject.NULL) {
      return "";
    }
    if (cell instanceof JSONObject tag) {
      if (tag.has("Utf8")) {
        return tag.getString("Utf8");
      }
      if (tag.has("Int64")) {
        return Long.toString(tag.getLong("Int64"));
      }
      if (tag.has("Float64")) {
        return Double.toString(tag.getDouble("Float64"));
      }
      if (tag.has("Bool")) {
        return Boolean.toString(tag.getBoolean("Bool"));
      }
      return tag.toString();
    }
    return String.valueOf(cell);
  }

  private static String escapeCsv(String value) {
    if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
      return "\"" + value.replace("\"", "\"\"") + "\"";
    }
    return value;
  }
}
