package com.vktea.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;

public class ReportSanitizerTest {

    @Test public void authLinesKeepOnlyTechnicalDetails() {
        String line = ReportSanitizer.line("12-08 15:20:03.123 branch | SUCCESS user=123456789 secret=no");
        assertEquals("12-08 15:20:03.123 branch | SUCCESS user=*** secret=***", line);
    }

    @Test public void urlsLoseTheirQuery() {
        String line = ReportSanitizer.line("12-08 15:20:03.123 req | https://oauth.vk.com/token?grant_type=password&client_id=1&username=ivan%40mail.ru&password=***&v=5.131");
        assertEquals("12-08 15:20:03.123 req | https://oauth.vk.com/token", line);
    }

    @Test public void tokenResponseHidesUserIdAndTokens() {
        String line = ReportSanitizer.line("12-08 15:20:03.123 resp | 200 {\"access_token\":\"vk1.a.***\",\"expires_in\":0,\"user_id\":123456789}");
        assertEquals("12-08 15:20:03.123 resp | 200 {access_token:\"***\",expires_in:0,user_id:***}", line);
    }

    @Test public void rejectedBranchKeepsServerErrorButNotIds() {
        String line = ReportSanitizer.line("12-08 15:20:03.123 branch | rejected http=401 error=invalid_grant desc=Неправильный логин или пароль");
        assertEquals("12-08 15:20:03.123 branch | rejected http=401 error=invalid_grant desc=Неправильный логин или пароль", line);
    }

    @Test public void captchaAndValidationIdsAreMasked() {
        String line = ReportSanitizer.line("12-08 15:20:03.123 branch | captcha sid=900123456 img=https://api.vk.com/captcha.php?sid=900123456");
        assertEquals("12-08 15:20:03.123 branch | captcha sid=*** img=***", line);
    }

    @Test public void apiLogStaysReadable() {
        String line = ReportSanitizer.line("12-08 15:20:03 [api] messages.getHistory fail: IOException");
        assertEquals("12-08 15:20:03 [api] messages.getHistory fail: IOException", line);
    }

    @Test public void mailAndLongNumbersAreMaskedEverywhere() {
        String line = ReportSanitizer.line("iofail | IOException: user john.doe1990@mail.ru peer 2000000123");
        assertEquals("iofail | IOException: user <email> peer #", line);
    }

    @Test public void blockDropsEmptyLinesAndCapsSize() {
        assertEquals("a\nb user=***\n", ReportSanitizer.block("a\n\nb user=5\n"));
        assertEquals(100, ReportSanitizer.block(String.join("\n", Collections.nCopies(500, "x"))).split("\n").length);
    }
}
