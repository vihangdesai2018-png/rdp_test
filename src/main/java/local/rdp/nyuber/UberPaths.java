package local.rdp.nyuber;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.json.JSONArray;
import org.json.JSONObject;

/** Path helpers and JSON config loaders for the isolated {@code data/uber/} tree. */
public final class UberPaths {

  private UberPaths() {}

  public static Path projectRoot() {
    Path cwd = Path.of("").toAbsolutePath().normalize();
    if (Files.isDirectory(cwd.resolve("data/uber"))) {
      return cwd;
    }
    throw new IllegalStateException("Run from project root (data/uber must exist).");
  }

  public static Path dataRoot() {
    return projectRoot().resolve("data/uber");
  }

  public static Path fhvhvRawDir() {
    return dataRoot().resolve("raw/fhvhv");
  }

  public static Path processedDir() {
    return dataRoot().resolve("processed");
  }

  public static Path mlTrainDir() {
    return dataRoot().resolve("ml/train");
  }

  public static Path mlTestDir() {
    return dataRoot().resolve("ml/test");
  }

  public static Path benchmarkDir() {
    return dataRoot().resolve("benchmark");
  }

  public static Path configDir() {
    return dataRoot().resolve("config");
  }

  /**
   * Repo-relative path for JSON reports and logs ({@code data/uber/...}). Avoids absolute paths
   * (usernames, home directories) in artifacts that may be shared or published.
   */
  public static String toRepoRelative(Path path) {
    Path root = projectRoot();
    Path normalized = path.toAbsolutePath().normalize();
    if (normalized.startsWith(root)) {
      return root.relativize(normalized).toString().replace('\\', '/');
    }
    Path fileName = path.getFileName();
    return fileName != null ? fileName.toString() : normalized.toString().replace('\\', '/');
  }

  public static JSONObject readJson(Path path) throws IOException {
    return new JSONObject(Files.readString(path, StandardCharsets.UTF_8));
  }

  public static JSONObject readSchema(String name) throws IOException {
    return readJson(configDir().resolve(name));
  }

  public static JSONObject readNycZones() throws IOException {
    return readJson(configDir().resolve("nyc_zones.json"));
  }

  public static String sqlInListInt(JSONArray ids) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < ids.length(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(ids.getLong(i));
    }
    return sb.toString();
  }
}
