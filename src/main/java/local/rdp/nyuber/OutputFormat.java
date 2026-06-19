package local.rdp.nyuber;

/** Output file format for pipeline sinks (Phase 1 GB data always stays Parquet). */
public enum OutputFormat {
  PARQUET("parquet"),
  CSV("csv");

  private final String extension;

  OutputFormat(String extension) {
    this.extension = extension;
  }

  public String extension() {
    return extension;
  }

  /** Read from {@code -Drdp.output.format=parquet|csv} (default parquet). */
  public static OutputFormat fromSystemProperty() {
    String raw = System.getProperty("rdp.output.format", "parquet").trim().toLowerCase();
    return switch (raw) {
      case "csv" -> CSV;
      case "parquet" -> PARQUET;
      default ->
          throw new IllegalArgumentException(
              "Unknown rdp.output.format=" + raw + " (use parquet or csv).");
    };
  }
}
