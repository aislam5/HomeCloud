package com.homecloud.folders;

import java.nio.charset.StandardCharsets;

public final class DirectoryName {
    private DirectoryName() {}

    public static boolean valid(String name) {
        return name != null && name.length() <= 510 && name.codePointCount(0, name.length()) <= 255
                && StandardCharsets.UTF_8.newEncoder().canEncode(name) && !name.equals(".") && !name.equals("..")
                && !name.codePoints().allMatch(DirectoryName::unicodeWhitespace)
                && name.codePoints().noneMatch(DirectoryName::invalidCharacter);
    }

    // Matches the Unicode White_Space set explicitly listed in Flyway V2.
    private static boolean unicodeWhitespace(int codePoint) {
        return codePoint >= 0x09 && codePoint <= 0x0d || codePoint == 0x20 || codePoint == 0x85
                || codePoint == 0xa0 || codePoint == 0x1680 || codePoint >= 0x2000 && codePoint <= 0x200a
                || codePoint == 0x2028 || codePoint == 0x2029 || codePoint == 0x202f
                || codePoint == 0x205f || codePoint == 0x3000;
    }

    private static boolean invalidCharacter(int codePoint) {
        return codePoint == '/' || codePoint == '\\' || Character.isISOControl(codePoint)
                || codePoint == 0x061c || codePoint == 0x200e || codePoint == 0x200f
                || codePoint >= 0x202a && codePoint <= 0x202e || codePoint >= 0x2066 && codePoint <= 0x2069;
    }
}
