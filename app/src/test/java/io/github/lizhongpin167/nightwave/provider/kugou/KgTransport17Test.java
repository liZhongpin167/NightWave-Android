package io.github.lizhongpin167.nightwave.provider.kugou;

import com.musicone.source.kugou.PlatformApiException;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class KgTransport17Test {
    private KgLibraryIssue classify(String message, Integer code) {
        return KgLibraryReadKt.libraryIssue(new PlatformApiException(message, code));
    }

    @Test public void rateLimitWithOrWithoutApiCode() {
        assertEquals(KgLibraryIssue.LIMIT, classify("ignored", 429));
        assertEquals(KgLibraryIssue.LIMIT, classify("酷狗云歌单请求失败（429）", null));
        assertEquals(KgLibraryIssue.LIMIT, classify("请求过于频繁", 0));
    }

    @Test public void rejectionDoesNotBecomeExpiry() {
        assertEquals(KgLibraryIssue.DIRECTORY_30227, classify("", 30227));
        assertEquals(KgLibraryIssue.VERIFY, classify("请完成安全验证", 30227));
        assertEquals(KgLibraryIssue.DENIED, classify("ignored", 403));
        assertEquals(KgLibraryIssue.VERIFY, classify("请完成安全验证", 403));
        assertEquals(KgLibraryIssue.SESSION, classify("ignored", 401));
        assertEquals(KgLibraryIssue.RESPONSE, classify("bad JSON 429", null));
        assertEquals(KgLibraryIssue.TIMEOUT, classify("ignored", 504));
    }
}
