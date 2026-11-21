// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * The bearer token check of the od execution entry (C1 "认证", "令牌即服务账号口令"). The token file holds one token
 * per line; during a rotation it holds the new and the old one, and both are accepted until the old line is removed.
 * Blank lines and lines starting with {@code #} are ignored, the lines are trimmed. The file is read again for every
 * call, so a rotation needs no restart. The comparison takes the same time whatever the position of a difference.
 */
public final class Tokens {
    public static final String HEADER = "authorization";
    public static final String SCHEME = "Bearer ";

    private Tokens() {
    }

    public static List<String> parse(String fileContent) {
        List<String> tokens = new ArrayList<>();
        if (fileContent == null) {
            return tokens;
        }
        for (String line : fileContent.split("\r?\n")) {
            String t = line.trim();
            if (!t.isEmpty() && !t.startsWith("#")) {
                tokens.add(t);
            }
        }
        return tokens;
    }

    /** Whether the value of the {@code authorization} header carries one of the tokens of the file. */
    public static boolean accepts(String fileContent, String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith(SCHEME)) {
            return false;
        }
        byte[] presented = authorizationHeader.substring(SCHEME.length()).trim().getBytes(StandardCharsets.UTF_8);
        if (presented.length == 0) {
            return false;
        }
        boolean ok = false;
        for (String token : parse(fileContent)) {
            ok |= MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), presented);
        }
        return ok;
    }
}
