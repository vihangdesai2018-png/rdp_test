package local.rdp.nyuber;

import java.util.ArrayList;
import java.util.List;

/**
 * Optional resource limits for laptop-friendly ETL runs.
 *
 * <p>Thread caps are applied via {@code POLARS_MAX_THREADS} / {@code RAYON_NUM_THREADS} environment
 * variables — set those in the launch script <em>before</em> starting the JVM. Sequential Phase 1 is
 * controlled with {@code -Drdp.etl.sequential=true} (one raw Parquet file per native pipeline).
 */
public final class EtlResourcePolicy {

  private EtlResourcePolicy() {}

  public static boolean sequentialInputFiles() {
    return Boolean.parseBoolean(System.getProperty("rdp.etl.sequential", "false"));
  }

  /** Zero means no cap. */
  public static int maxInputFiles() {
    return Math.max(0, Integer.parseInt(System.getProperty("rdp.etl.max.input.files", "0")));
  }

  public static List<java.nio.file.Path> applyFileCap(List<java.nio.file.Path> files) {
    int max = maxInputFiles();
    if (max <= 0 || files.size() <= max) {
      return files;
    }
    return new ArrayList<>(files.subList(0, max));
  }

  public static void logActiveSettings() {
    if (sequentialInputFiles()) {
      System.out.println(
          "Resource limit: sequential Phase 1 (one FHVHV file per pipeline, lower peak RAM)");
    }
    int max = maxInputFiles();
    if (max > 0) {
      System.out.println("Resource limit: max input Parquet files = " + max);
    }
    String polars = System.getenv("POLARS_MAX_THREADS");
    String rayon = System.getenv("RAYON_NUM_THREADS");
    if (polars != null || rayon != null) {
      System.out.println(
          "Resource limit: POLARS_MAX_THREADS="
              + (polars != null ? polars : "(unset)")
              + ", RAYON_NUM_THREADS="
              + (rayon != null ? rayon : "(unset)"));
    }
  }
}
