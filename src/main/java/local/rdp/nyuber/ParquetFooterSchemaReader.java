package local.rdp.nyuber;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Reads leaf column names from a Parquet file footer (no extra Maven dependencies).
 *
 * <p>Parquet stores schema metadata in the file footer as Thrift-serialized {@code FileMetaData}.
 * {@code SchemaElement.name} values appear as a length-prefixed UTF-8 string after Thrift field
 * marker {@code 0x18}; this reader collects those names and applies lightweight type heuristics so
 * the ETL can build an RDP ingest schema without a prior TLC data dictionary.
 */
public final class ParquetFooterSchemaReader {

  private static final Pattern LICENSE_OR_BASE_CODE = Pattern.compile("^[A-Z]{1,3}[0-9]{3,}$");

  private static final Set<String> NOISE =
      Set.of(
          "SNAPPY",
          "GZIP",
          "LZO",
          "BROTLI",
          "LZ4",
          "ZSTD",
          "UNCOMPRESSED",
          "PLAIN",
          "RLE",
          "BIT_PACKED",
          "DELTA_BINARY_PACKED",
          "DELTA_LENGTH_BYTE_ARRAY",
          "DELTA_BYTE_ARRAY",
          "RLE_DICTIONARY",
          "BYTE_STREAM_SPLIT",
          "root",
          "schema",
          "pandas",
          "Polars",
          "polars",
          "ARROW",
          "spark_schema",
          "org.apache.spark");

  private ParquetFooterSchemaReader() {}

  /** Build an RDP serde schema ({@code fields: [{name, data_type}]}) from Parquet footer metadata. */
  public static JSONObject readSchema(Path parquetFile) throws IOException {
    byte[] metadata = readFooterMetadata(parquetFile);
    List<String> names = extractSchemaElementNames(metadata);
    if (names.isEmpty()) {
      throw new IOException("No column names found in Parquet footer: " + parquetFile);
    }

    JSONObject schema = new JSONObject();
    JSONArray fields = new JSONArray();
    for (String name : names) {
      fields.put(new JSONObject().put("name", name).put("data_type", guessRdpType(name)));
    }
    schema.put("fields", fields);
    return schema;
  }

  private static byte[] readFooterMetadata(java.nio.file.Path parquetFile) throws IOException {
    try (RandomAccessFile raf = new RandomAccessFile(parquetFile.toFile(), "r")) {
      long fileLen = raf.length();
      if (fileLen < 12) {
        throw new IOException("File too small to be Parquet: " + parquetFile);
      }
      raf.seek(fileLen - 8);
      byte[] lenBuf = new byte[4];
      raf.readFully(lenBuf);
      int metadataLen = littleEndianInt(lenBuf);
      if (metadataLen <= 0 || metadataLen > fileLen - 8) {
        throw new IOException("Invalid Parquet metadata length in " + parquetFile);
      }
      raf.seek(fileLen - 8 - metadataLen);
      byte[] metadata = new byte[metadataLen];
      raf.readFully(metadata);
      return metadata;
    }
  }

  /**
   * Extract {@code SchemaElement.name} strings from Thrift-compact Parquet footer metadata.
   *
   * <p>In practice, TLC/NYC Parquet files encode each name as {@code 0x18}, one-byte length, then
   * UTF-8 bytes — not as bare length-prefixed strings scattered through the blob.
   */
  private static List<String> extractSchemaElementNames(byte[] metadata) {
    Set<String> ordered = new LinkedHashSet<>();
    for (int i = 0; i < metadata.length - 3; i++) {
      if ((metadata[i] & 0xFF) != 0x18) {
        continue;
      }
      int len = metadata[i + 1] & 0xFF;
      if (len < 3 || len > 64 || i + 2 + len > metadata.length) {
        continue;
      }
      String candidate = new String(metadata, i + 2, len, StandardCharsets.UTF_8);
      if (!isLikelyColumnName(candidate) || NOISE.contains(candidate)) {
        continue;
      }
      ordered.add(candidate);
    }
    return new ArrayList<>(ordered);
  }

  /** Reject Thrift/binary false positives (license codes, compression tokens, etc.). */
  private static boolean isLikelyColumnName(String name) {
    if (name.length() < 3 || name.length() > 64) {
      return false;
    }
    if (!Character.isJavaIdentifierStart(name.charAt(0))) {
      return false;
    }
    for (int i = 1; i < name.length(); i++) {
      if (!Character.isJavaIdentifierPart(name.charAt(i))) {
        return false;
      }
    }
    if (LICENSE_OR_BASE_CODE.matcher(name).matches()) {
      return false;
    }
    if (name.indexOf('_') < 0 && !name.endsWith("ID") && Character.isUpperCase(name.charAt(0))) {
      return false;
    }
    if (name.indexOf('_') >= 0) {
      return true;
    }
    for (int i = 0; i < name.length(); i++) {
      if (Character.isLowerCase(name.charAt(i))) {
        return true;
      }
    }
    return name.endsWith("ID");
  }

  private static int littleEndianInt(byte[] b) {
    return (b[0] & 0xFF) | ((b[1] & 0xFF) << 8) | ((b[2] & 0xFF) << 16) | ((b[3] & 0xFF) << 24);
  }

  /**
   * Map a discovered column name to an RDP {@code data_type}.
   *
   * <p>TLC FHVHV Parquet is mostly numeric; default to {@code Float64} rather than {@code Utf8} so
   * RDP probe ingest matches on-disk Parquet types. Datetime columns are dropped before ingest.
   */
  static String guessRdpType(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    if (lower.endsWith("_flag")) {
      return "Int64";
    }
    if (lower.endsWith("id") || lower.contains("locationid")) {
      return "Int64";
    }
    if (lower.equals("trip_time") || lower.equals("hod") || lower.contains("day_of_week")) {
      return "Int64";
    }
    if (lower.contains("datetime") || lower.endsWith("_date") || lower.endsWith("_time_stamp")) {
      return "Int64";
    }
    if (lower.contains("license") || lower.contains("_num") || lower.contains("base_num")) {
      return "Utf8";
    }
    return "Float64";
  }
}
