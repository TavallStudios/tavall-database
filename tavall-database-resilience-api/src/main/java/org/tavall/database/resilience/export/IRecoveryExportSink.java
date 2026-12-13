package org.tavall.database.resilience.export;

import java.io.IOException;

/**
 * Off-host destination for encrypted recovery exports (object storage, another host's NFS, a backup service).
 * The sink receives ciphertext only; key material is never passed to it.
 */
@FunctionalInterface
public interface IRecoveryExportSink {

    void store(String exportName, byte[] encryptedArchive) throws IOException;
}
