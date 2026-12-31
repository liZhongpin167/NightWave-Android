package io.github.lizhongpin167.nightwave.provider.kugou;

import com.musicone.source.kugou.PlatformApiException;
import com.musicone.source.kugou.PlatformSecurityVerificationRequired;

// The bundled SDK exposes these JVM exception types but marks them Kotlin-internal.
// Keep this small, typed adapter at the boundary. No reflection or exception logging.
final class KgServiceStatus {
    static boolean verification(Throwable failure) {
        return failure instanceof PlatformSecurityVerificationRequired;
    }

    static Integer code(Throwable failure) {
        if (!(failure instanceof PlatformApiException)) return null;
        return ((PlatformApiException) failure).getApiCode();
    }

    static boolean platform(Throwable failure) {
        return failure instanceof PlatformApiException;
    }
}
