package org.tavall.database.resilience.export;

import java.io.IOException;
import org.tavall.database.resilience.journal.IMutationJournal;

/**
 * Permanent-node-loss protection: exports uncommitted journal state encrypted (authenticated encryption) to an
 * off-host sink, and restores it into a replacement node's journal. A tampered or wrongly keyed archive fails
 * closed and restores nothing.
 */
public interface IJournalRecoveryExporter {

    RecoveryExportResult export(IRecoveryExportSink sink) throws IOException;

    RecoveryRestoreResult restore(byte[] encryptedArchive, IMutationJournal target) throws IOException;

    /** @return highest journal sequence covered by the last successful export, or {@code 0} */
    long lastExportedSequence();
}
