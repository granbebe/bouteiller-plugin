package io.jenkins.plugins.bouteiller.util;

import hudson.XmlFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Loading of the XML files of the stores of the plugin (registrations, SonarQube and Dependency-Track indexes).
 *
 * <p>A file that cannot be read (truncated by a full disk, edited by hand, written by an incompatible version) must
 * never be overwritten by the next save of a store that started empty: its content would be lost for good. It is
 * moved aside, as {@code <name>.unreadable-<UTC timestamp>}, with a SEVERE log telling the administrator where it is,
 * and the store starts empty. This keeps the plugin usable (devices register again, builds fill the indexes again)
 * instead of failing every change until someone repairs the file, while the original stays available to be restored.
 * Only when the file cannot even be moved aside does the store refuse to save, so as not to overwrite it.
 */
public final class StoreFiles {
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC);

    private StoreFiles() {}

    /**
     * Reads {@code file}, when it exists, into {@code store}.
     *
     * @param reset empties the store, which a read that failed may have left half filled
     * @param what  what the file holds, for the logs ("the Bouteiller registrations")
     * @return whether the store may write the file: false when it could neither be read nor moved aside
     */
    public static boolean load(XmlFile file, Object store, Runnable reset, Logger logger, String what) {
        if (!file.exists()) {
            return true;
        }
        try {
            file.unmarshal(store);
            return true;
        } catch (IOException | RuntimeException e) {
            reset.run();
            Path path = file.getFile().toPath();
            Path aside = path.resolveSibling(path.getFileName() + ".unreadable-" + TIMESTAMP.format(Instant.now()));
            try {
                Files.move(path, aside);
            } catch (IOException moveFailure) {
                e.addSuppressed(moveFailure);
                logger.log(Level.SEVERE, "Cannot read " + what + " from " + path + ", nor move the file aside: it is"
                        + " left untouched and nothing will be saved until it is repaired or removed and Jenkins"
                        + " restarted", e);
                return false;
            }
            logger.log(Level.SEVERE, "Cannot read " + what + " from " + path + ": the file was moved to " + aside
                    + " and the plugin starts without them; restore it once repaired, Jenkins stopped", e);
            return true;
        }
    }
}
