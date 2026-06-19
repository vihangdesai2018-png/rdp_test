package local.rdp.nyuber;

import io.github.scorpio_datalake.rust_data_processing.ffi.RdpNativeJson;
import io.github.scorpio_datalake.rust_data_processing.scenario.PytestMirrorAssertions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Discovers Uber dataset schemas before ETL, writes them under {@code data/uber/config/}, and builds
 * SQL from discovered column names (no hard-coded TLC data dictionary required).
 */
public final class SchemaDiscoverer {

  private static final int PROBE_MAX_ROWS = 50;

  private SchemaDiscoverer() {}

  /** Discover FHVHV schema from the first Parquet file, validate with a small RDP probe ingest. */
  public static DiscoveredSchema discoverFhvhv(RdpSession session, List<Path> parquetFiles)
      throws Throwable {
    if (parquetFiles.isEmpty()) {
      throw new IllegalStateException("No Parquet files to discover schema from.");
    }
    Path sample = parquetFiles.getFirst();
    JSONObject schema = ParquetFooterSchemaReader.readSchema(sample);
    schema = filterFhvhvIngestSchema(schema);
    schema = refineWithRdpProbe(session, sample, schema, "parquet");
    Path out = UberPaths.configDir().resolve("discovered_fhvhv.schema.json");
    writeSchema(out, schema, sample, parquetFiles.size());
    System.out.println("Discovered FHVHV schema (" + schema.getJSONArray("fields").length() + " columns) -> " + out);
    return new DiscoveredSchema(schema, out);
  }

  /** Discover schema from cleaned FHVHV Parquet (Phase 1 output). */
  public static DiscoveredSchema discoverCleanFhvhv(RdpSession session, Path cleanParquet)
      throws Throwable {
    JSONObject schema = ParquetFooterSchemaReader.readSchema(cleanParquet);
    schema = refineWithRdpProbe(session, cleanParquet, schema, "parquet");
    Path out = UberPaths.configDir().resolve("discovered_fhvhv_clean.schema.json");
    writeSchema(out, schema, cleanParquet, 1);
    System.out.println(
        "Discovered clean FHVHV schema (" + schema.getJSONArray("fields").length() + " columns) -> " + out);
    return new DiscoveredSchema(schema, out);
  }

  /** Build NYC airport → Manhattan ML feature SQL from cleaned FHVHV columns. */
  public static String buildNycMlFeatureSql(DiscoveredSchema clean, JSONObject zones) {
    Map<String, String> cols = clean.columnMap();
    String pu = requireColumn(cols, "PULocationID", "pickup_location_id");
    String du = requireColumn(cols, "DOLocationID", "dropoff_location_id");
    String tripTime = requireColumn(cols, "trip_time", "trip_seconds", "trip_duration");
    String tripMiles = requireColumn(cols, "trip_miles", "trip_distance", "miles");
    String isAirport = optionalColumn(cols, "is_airport_trip");
    String baseFare = optionalColumn(cols, "base_passenger_fare", "fare_amount", "base_fare");
    String tips = optionalColumn(cols, "tips", "tip_amount");
    String tolls = optionalColumn(cols, "tolls", "toll_amount");
    String congestion = optionalColumn(cols, "congestion_surcharge", "congestion_fee");

    String airportIn = UberPaths.sqlInListInt(zones.getJSONArray("airport_location_ids"));
    String manhattanIn = UberPaths.sqlInListInt(zones.getJSONArray("manhattan_destination_ids"));

    StringBuilder select = new StringBuilder("SELECT\n");
    select.append("  ").append(pu).append(",\n");
    select.append("  ").append(du).append(",\n");
    select.append("  ").append(tripTime).append(",\n");
    select.append("  ").append(tripMiles);
    appendOptional(select, baseFare);
    appendOptional(select, tips);
    appendOptional(select, tolls);
    appendOptional(select, congestion);
    if (isAirport != null) {
      select.append(",\n  ").append(isAirport);
    }
    select
        .append(",\n  CASE WHEN ")
        .append(tripMiles)
        .append(" >= 10 THEN 1 ELSE 0 END AS long_trip")
        .append(",\n  CASE WHEN ")
        .append(tripTime)
        .append(" >= 1800 THEN 1 ELSE 0 END AS long_duration")
        .append("\nFROM df\nWHERE ")
        .append(du)
        .append(" IN (")
        .append(manhattanIn)
        .append(")\n  AND (")
        .append(pu)
        .append(" IN (")
        .append(airportIn)
        .append(")");
    if (isAirport != null) {
      select.append(" OR ").append(isAirport).append(" = 1");
    }
    select.append(")");
    return select.toString();
  }

  /** Schema for Phase 2 feature file and train/test splits. */
  public static JSONObject buildNycMlOutputSchema(DiscoveredSchema clean) {
    Map<String, String> cols = clean.columnMap();
    JSONObject schema = new JSONObject();
    JSONArray fields = new JSONArray();
    addField(fields, requireColumn(cols, "PULocationID", "pickup_location_id"), "Int64");
    addField(fields, requireColumn(cols, "DOLocationID", "dropoff_location_id"), "Int64");
    addField(fields, requireColumn(cols, "trip_time", "trip_seconds"), "Int64");
    addField(fields, requireColumn(cols, "trip_miles", "trip_distance"), "Float64");
    String baseFare = optionalColumn(cols, "base_passenger_fare", "fare_amount");
    if (baseFare != null) {
      addField(fields, baseFare, "Float64");
    }
    String tips = optionalColumn(cols, "tips", "tip_amount");
    if (tips != null) {
      addField(fields, tips, "Float64");
    }
    String tolls = optionalColumn(cols, "tolls", "toll_amount");
    if (tolls != null) {
      addField(fields, tolls, "Float64");
    }
    String congestion = optionalColumn(cols, "congestion_surcharge", "congestion_fee");
    if (congestion != null) {
      addField(fields, congestion, "Float64");
    }
    if (optionalColumn(cols, "is_airport_trip") != null) {
      addField(fields, "is_airport_trip", "Int64");
    }
    addField(fields, "long_trip", "Int64");
    addField(fields, "long_duration", "Int64");
    schema.put("fields", fields);
    return schema;
  }

  /** Build FHVHV clean SQL using discovered column names (case-insensitive match). */
  public static String buildFhvhvCleanSql(DiscoveredSchema discovered) {
    Map<String, String> cols = discovered.columnMap();
    String pu = requireColumn(cols, "PULocationID", "pickup_location_id", "pu_location_id");
    String du = requireColumn(cols, "DOLocationID", "dropoff_location_id", "do_location_id");
    String tripTime = requireColumn(cols, "trip_time", "trip_seconds", "trip_duration");
    String tripMiles = requireColumn(cols, "trip_miles", "trip_distance", "miles");
    String airportFee = optionalColumn(cols, "airport_fee", "airport_charge");
    String baseFare = optionalColumn(cols, "base_passenger_fare", "fare_amount", "base_fare");
    String tips = optionalColumn(cols, "tips", "tip_amount");
    String tolls = optionalColumn(cols, "tolls", "toll_amount");
    String congestion = optionalColumn(cols, "congestion_surcharge", "congestion_fee");

    StringBuilder select = new StringBuilder("SELECT\n");
    select.append("  ").append(pu).append(",\n");
    select.append("  ").append(du).append(",\n");
    select.append("  ").append(tripTime).append(",\n");
    select.append("  ").append(tripMiles);
    appendOptional(select, baseFare);
    appendOptional(select, airportFee);
    appendOptional(select, tips);
    appendOptional(select, tolls);
    appendOptional(select, congestion);
    if (airportFee != null) {
      select.append(",\n  CASE WHEN ").append(airportFee).append(" > 0 THEN 1 ELSE 0 END AS is_airport_trip");
    } else {
      select.append(",\n  0 AS is_airport_trip");
    }
    select
        .append("\nFROM df\nWHERE ")
        .append(tripTime)
        .append(" IS NOT NULL\n  AND ")
        .append(tripTime)
        .append(" > 0\n  AND ")
        .append(tripMiles)
        .append(" > 0\n  AND ")
        .append(pu)
        .append(" IS NOT NULL\n  AND ")
        .append(du)
        .append(" IS NOT NULL");
    return select.toString();
  }

  /** Ingest schema for Phase 1 SQL output (cleaned FHVHV Parquet), derived from raw discovery. */
  public static JSONObject buildCleanFhvhvIngestSchema(DiscoveredSchema rawDiscovered) {
    Map<String, String> cols = rawDiscovered.columnMap();
    JSONArray fields = new JSONArray();
    addField(fields, requireColumn(cols, "PULocationID", "pickup_location_id"), "Int64");
    addField(fields, requireColumn(cols, "DOLocationID", "dropoff_location_id"), "Int64");
    addField(fields, requireColumn(cols, "trip_time", "trip_seconds"), "Int64");
    addField(fields, requireColumn(cols, "trip_miles", "trip_distance"), "Float64");
    String baseFare = optionalColumn(cols, "base_passenger_fare", "fare_amount");
    if (baseFare != null) {
      addField(fields, baseFare, "Float64");
    }
    String tips = optionalColumn(cols, "tips", "tip_amount");
    if (tips != null) {
      addField(fields, tips, "Float64");
    }
    String tolls = optionalColumn(cols, "tolls", "toll_amount");
    if (tolls != null) {
      addField(fields, tolls, "Float64");
    }
    String congestion = optionalColumn(cols, "congestion_surcharge", "congestion_fee");
    if (congestion != null) {
      addField(fields, congestion, "Float64");
    }
    addField(fields, "is_airport_trip", "Int64");
    JSONObject schema = new JSONObject();
    schema.put("fields", fields);
    return schema;
  }

  /** Drop columns RDP cannot coerce or that Phase 1 SQL does not use. */
  private static JSONObject filterFhvhvIngestSchema(JSONObject schema) {
    JSONArray in = schema.getJSONArray("fields");
    JSONArray out = new JSONArray();
    for (int i = 0; i < in.length(); i++) {
      JSONObject field = in.getJSONObject(i);
      String lower = field.getString("name").toLowerCase(Locale.ROOT);
      if (lower.contains("datetime")) {
        continue;
      }
      if (lower.endsWith("_flag")) {
        continue;
      }
      if (lower.contains("license") || lower.contains("_num") || lower.contains("base_num")) {
        continue;
      }
      out.put(field);
    }
    JSONObject filtered = new JSONObject();
    filtered.put("fields", out);
    return filtered;
  }

  private static JSONObject refineWithRdpProbe(
      RdpSession session, Path sample, JSONObject schema, String format) throws Throwable {
    JSONObject payload = new JSONObject();
    payload.put("paths", new JSONArray().put(sample.toAbsolutePath().normalize().toString()));
    payload.put("schema", schema);
    JSONObject options = new JSONObject().put("format", format).put("max_rows", PROBE_MAX_ROWS);
    payload.put("options", options);
    payload.put("response", new JSONObject().put("mode", "dataset").put("max_rows", PROBE_MAX_ROWS));

    JSONObject root =
        RdpNativeJson.invokeIngestOrderedPathsJson(
            session.linker(), session.lookup(), session.arena(), payload.toString());
    PytestMirrorAssertions.assertEnvelopeOk(root);
    JSONObject dataset = root.getJSONObject("interchange").getJSONObject("dataset");
    JSONObject refined = dataset.getJSONObject("schema");
    System.out.println(
        "RDP probe ingest OK: "
            + refined.getJSONArray("fields").length()
            + " columns, "
            + dataset.getJSONArray("rows").length()
            + " sample rows from "
            + sample.getFileName());
    return refined;
  }

  private static void writeSchema(Path out, JSONObject schema, Path sampleFile, int fileCount)
      throws IOException {
    Files.createDirectories(out.getParent());
    JSONObject doc = new JSONObject();
    doc.put("discovered_at", java.time.Instant.now().toString());
    doc.put("sample_file", UberPaths.toRepoRelative(sampleFile));
    doc.put("file_count", fileCount);
    doc.put("fields", schema.getJSONArray("fields"));
    Files.writeString(out, doc.toString(2), StandardCharsets.UTF_8);
  }

  private static void appendOptional(StringBuilder select, String column) {
    if (column != null) {
      select.append(",\n  ").append(column);
    }
  }

  private static String requireColumn(Map<String, String> cols, String... candidates) {
    String found = optionalColumn(cols, candidates);
    if (found == null) {
      throw new IllegalStateException(
          "Required column not found. Tried: "
              + String.join(", ", candidates)
              + ". Discovered: "
              + cols.keySet());
    }
    return found;
  }

  private static String optionalColumn(Map<String, String> cols, String... candidates) {
    for (String candidate : candidates) {
      String key = candidate.toLowerCase(Locale.ROOT);
      if (cols.containsKey(key)) {
        return cols.get(key);
      }
    }
    return null;
  }

  private static void addField(JSONArray fields, String name, String type) {
    fields.put(new JSONObject().put("name", name).put("data_type", type));
  }

  /** Discovered schema with case-insensitive column lookup. */
  public record DiscoveredSchema(JSONObject schema, Path savedPath) {

    public Map<String, String> columnMap() {
      Map<String, String> map = new LinkedHashMap<>();
      JSONArray fields = schema.getJSONArray("fields");
      for (int i = 0; i < fields.length(); i++) {
        JSONObject field = fields.getJSONObject(i);
        map.put(field.getString("name").toLowerCase(Locale.ROOT), field.getString("name"));
      }
      return map;
    }

    public JSONObject ingestSchema() {
      JSONObject copy = new JSONObject();
      copy.put("fields", schema.getJSONArray("fields"));
      return copy;
    }
  }
}
