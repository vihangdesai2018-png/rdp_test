package local.rdp.nyuber;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Standalone schema discovery entry point — run via {@code scripts/discover_uber_schema.ps1}.
 */
public final class SchemaDiscoveryTool {

  private SchemaDiscoveryTool() {}

  public static void main(String[] args) throws Throwable {
    UberPaths.projectRoot();
    Files.createDirectories(UberPaths.configDir());

    boolean mlOnly = false;
    for (String arg : args) {
      if ("--ml-only".equals(arg)) {
        mlOnly = true;
      }
    }

    try (RdpSession session = new RdpSession()) {
      if (!mlOnly) {
        List<Path> parquet = listParquet(UberPaths.fhvhvRawDir());
        if (parquet.isEmpty()) {
          System.out.println("No FHVHV Parquet in data/uber/raw/fhvhv/ — skip (run scripts/download_uber_data.ps1 first).");
        } else {
          SchemaDiscoverer.DiscoveredSchema discovered = SchemaDiscoverer.discoverFhvhv(session, parquet);
          System.out.println("FHVHV clean SQL preview:");
          System.out.println(SchemaDiscoverer.buildFhvhvCleanSql(discovered));
        }
      }

      Path clean = UberPaths.processedDir().resolve("fhvhv_clean.parquet");
      if (!Files.isRegularFile(clean)) {
        System.out.println("No fhvhv_clean.parquet yet — run Phase 1 ETL for NYC ML SQL preview.");
      } else {
        SchemaDiscoverer.DiscoveredSchema cleanSchema = SchemaDiscoverer.discoverCleanFhvhv(session, clean);
        System.out.println("NYC ML feature SQL preview:");
        System.out.println(SchemaDiscoverer.buildNycMlFeatureSql(cleanSchema, UberPaths.readNycZones()));
      }
    }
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
}
