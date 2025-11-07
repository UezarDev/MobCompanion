package uezar.mobcompanion.util;

/** Minimal logger wrapper for consistent debug output. */
public final class ModLogger {
    private ModLogger() {}

    /** Print a debug message to stdout with a project prefix. */
    public static void debug(String msg) {
        System.out.println("[MobCompanion] " + msg);
    }
}
