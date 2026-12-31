package com.autocall.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class PhoneMatcherTest {
    @Test
    public void findsPhoneWhenKeywordIsPresent() {
        assertEquals("13800138000", PhoneMatcher.findPhone(
                "玉林 13800138000", PhoneMatcher.parseKeywords("玉林 容县 南宁")));
    }

    @Test
    public void acceptsCountryCodeAndChineseCommaSeparatedKeywords() {
        assertEquals("13912345678", PhoneMatcher.findPhone(
                "南宁 +86 13912345678", PhoneMatcher.parseKeywords("玉林，南宁")));
    }

    @Test
    public void explicitPhoneClickDoesNotRequireKeyword() {
        assertEquals("13800138000", PhoneMatcher.findPhoneInText("13800138000"));
    }

    @Test
    public void acceptsCommonPhoneNumberSeparators() {
        assertEquals("13800138000", PhoneMatcher.findPhoneInText("拨打 138-0013-8000"));
        assertEquals("13912345678", PhoneMatcher.findPhoneInText("号码：+86 139 1234 5678"));
    }

    @Test
    public void findsPhoneBesideWeChatPhonePrompt() {
        assertEquals("18775821323", PhoneMatcher.findPhoneNearMarker(
                "18775821323 可能是一个电话号码，你可以 呼叫 复制号码",
                "可能是一个电话号码"));
        assertNull(PhoneMatcher.findPhoneNearMarker(
                "13800138000 复制号码", "可能是一个电话号码"));
    }

    @Test
    public void ignoresPhoneWithoutKeywordOrInvalidLongDigitSequence() {
        assertNull(PhoneMatcher.findPhone(
                "13800138000", PhoneMatcher.parseKeywords("玉林 南宁")));
        assertNull(PhoneMatcher.findPhone(
                "玉林 113800138000", PhoneMatcher.parseKeywords("玉林")));
    }
    @Test
    public void excludesBeforeCallingAndNormalizesFullWidthAndCase() {
        PhoneMatcher.Result result = PhoneMatcher.evaluate("南宁 已联系 １３８００１３８０００",
                PhoneMatcher.parseKeywords("南宁"), PhoneMatcher.parseOptionalKeywords("已联系，取消"));
        assertEquals("已联系", result.exclusion);
        assertEquals(false, result.matches());
        assertEquals(true, PhoneMatcher.evaluate("CALL １３８００１３８０００",
                PhoneMatcher.parseKeywords("call"), PhoneMatcher.parseOptionalKeywords("")).matches());
    }

    @Test
    public void refusesDifferentNumbersButAllowsRepeatedSameNumber() {
        assertEquals(false, PhoneMatcher.evaluate("南宁 13800138000 13912345678",
                PhoneMatcher.parseKeywords("南宁"), PhoneMatcher.parseOptionalKeywords("")).matches());
        assertEquals(true, PhoneMatcher.evaluate("南宁 13800138000 13800138000",
                PhoneMatcher.parseKeywords("南宁"), PhoneMatcher.parseOptionalKeywords("")).matches());
    }

    @Test
    public void optionalExclusionsNeverFallBackToDefaults() {
        assertEquals(true, PhoneMatcher.parseOptionalKeywords("，； ").isEmpty());
        assertEquals(true, PhoneMatcher.evaluate("南宁 13800138000",
                PhoneMatcher.parseKeywords("南宁"), PhoneMatcher.parseOptionalKeywords("")).matches());
    }
}
