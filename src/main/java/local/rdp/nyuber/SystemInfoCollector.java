package local.rdp.nyuber;

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import org.json.JSONObject;

/**
 * Collects non-PII host and runtime facts for benchmark reports.
 *
 * <p>Intentionally excludes usernames, hostnames, home directories, MAC addresses, and any trip or
 * passenger fields. Safe to publish in benchmark markdown shared publicly.
 */
public final class SystemInfoCollector {

  private SystemInfoCollector() {}

  /** Snapshot of machine and JVM characteristics at benchmark start. */
  public static JSONObject collect() {
    JSONObject env = new JSONObject();
    env.put("os_name", System.getProperty("os.name", "unknown"));
    env.put("os_arch", System.getProperty("os.arch", "unknown"));
    env.put("os_version", System.getProperty("os.version", "unknown"));
    env.put("java_version", System.getProperty("java.version", "unknown"));
    env.put("java_vendor", System.getProperty("java.vendor", "unknown"));
    env.put("cpu_logical_processors", Runtime.getRuntime().availableProcessors());

    String cpuModel = System.getenv("PROCESSOR_IDENTIFIER");
    if (cpuModel == null || cpuModel.isBlank()) {
      cpuModel = ManagementFactory.getOperatingSystemMXBean().getName();
    }
    env.put("cpu_model", cpuModel.trim());

    OperatingSystemMXBean osBean = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    env.put("ram_total_gb", roundGb(osBean.getTotalMemorySize()));
    env.put("ram_free_gb", roundGb(osBean.getFreeMemorySize()));
    env.put("jvm_max_heap_gb", roundGb(Runtime.getRuntime().maxMemory()));

    env.put("rdp_jvm_artifact", "rust-data-processing-jvm");
    env.put("rdp_native_artifact", "rdp-jvm-sys (Maven classifier)");
    env.put("jvm_flags", "--enable-preview --enable-native-access=ALL-UNNAMED");
    return env;
  }

  private static double roundGb(long bytes) {
    if (bytes <= 0) {
      return 0;
    }
    return Math.round(bytes / 1_073_741_824.0 * 1000.0) / 1000.0;
  }
}
