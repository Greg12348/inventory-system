package com.libo.inventory.common.storage;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;

/** Private object storage. The caller controls authorization and generates object keys. */
public interface ObjectStorage {
    /** Reads the stream synchronously. The caller closes it after this method returns. */
    void upload(String objectKey, InputStream content, long sizeBytes, String contentType);

    /** Returns a temporary read link. Treat the link as a credential. */
    URI createDownloadUrl(String objectKey, Duration validity);

    /** Deleting an already absent object succeeds. */
    void delete(String objectKey);
}
