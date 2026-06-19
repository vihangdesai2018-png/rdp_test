package local.rdp.nyuber;

import io.github.scorpio_datalake.rust_data_processing.ffi.RdpNativeJson;
import java.lang.foreign.Arena;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * Panama FFM session wrapping a loaded {@code rdp_jvm_sys} native library.
 *
 * <p>One {@link RdpSession} per ETL run: creates a confined {@link Arena} for native memory and a
 * {@link SymbolLookup} used by {@link io.github.scorpio_datalake.rust_data_processing.ffi.RdpNativeJson}
 * downcalls. Close the session when finished to release native resources.
 *
 * <p>The native library resolves automatically from the {@code rdp-jvm-sys} Maven classifier JAR on
 * the classpath (see {@code pom.xml}). Override with {@code RDP_JVM_SYS} or
 * {@code -Drdp.jvm.sys.library} only when debugging a custom build.
 */
public final class RdpSession implements AutoCloseable {

  private final Linker linker;
  private final Arena arena;
  private final SymbolLookup lookup;

  /** Load native library and prepare linker + symbol lookup. */
  public RdpSession() {
    Path lib = RdpNativeJson.resolveNativeLibraryFromEnvOrProperty();
    if (lib == null) {
      throw new IllegalStateException(
          "Native library not found. Add rdp-jvm-sys classifier to Maven dependencies.");
    }
    this.linker = Linker.nativeLinker();
    this.arena = Arena.ofConfined();
    this.lookup = SymbolLookup.libraryLookup(lib, arena);
  }

  public Linker linker() {
    return linker;
  }

  public Arena arena() {
    return arena;
  }

  public SymbolLookup lookup() {
    return lookup;
  }

  @Override
  public void close() {
    arena.close();
  }
}
