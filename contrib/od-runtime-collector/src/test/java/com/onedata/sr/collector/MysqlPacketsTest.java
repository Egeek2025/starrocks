// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The packet decoder, with packets built here after the MySQL protocol (the edge cases no capture covers); the
 * packets the FE really wrote in K0a are the second set, {@link MysqlPacketsK0aSamplesTest} (AGENTS.md "测试先行" 4). Revert items: K9 the NULL marker, K10 the EOF/row distinction, K11 the multi-byte length-encoded
 * integers.
 */
public class MysqlPacketsTest {

    /** What the listener received, as text. */
    static final class Recorded implements MysqlPackets.Listener {
        final List<String> events = new ArrayList<>();
        final List<MysqlPackets.ColumnDef> columns = new ArrayList<>();

        @Override
        public void onColumns(List<MysqlPackets.ColumnDef> cols) {
            columns.addAll(cols);
            StringBuilder sb = new StringBuilder("columns");
            for (MysqlPackets.ColumnDef c : cols) {
                sb.append(' ').append(c.name).append(':').append(c.type).append(':').append(c.flags);
            }
            events.add(sb.toString());
        }

        @Override
        public void onRow(List<byte[]> cells) {
            StringBuilder sb = new StringBuilder("row");
            for (byte[] c : cells) {
                sb.append(' ').append(c == null ? "NULL" : "[" + new String(c, StandardCharsets.UTF_8) + "]");
            }
            events.add(sb.toString());
        }

        @Override
        public void onEnd(MysqlPackets.End end) {
            events.add("end " + end.kind + (end.kind == MysqlPackets.EndKind.ERR
                    ? " " + end.errorCode + " " + end.sqlState + " " + end.message
                    : end.kind == MysqlPackets.EndKind.OK ? " " + end.affectedRows : ""));
        }
    }

    // ---------------------------------------------------------------------------------------- packet builders

    static final class P {
        private final ByteArrayOutputStream b = new ByteArrayOutputStream();

        P u8(int v) {
            b.write(v);
            return this;
        }

        P u16(int v) {
            return u8(v & 0xFF).u8((v >> 8) & 0xFF);
        }

        P u32(long v) {
            return u16((int) (v & 0xFFFF)).u16((int) ((v >> 16) & 0xFFFF));
        }

        P lenenc(long v) {
            if (v < 0xFB) {
                return u8((int) v);
            }
            if (v < 0x10000) {
                return u8(0xFC).u16((int) v);
            }
            if (v < 0x1000000) {
                return u8(0xFD).u16((int) (v & 0xFFFF)).u8((int) (v >> 16));
            }
            return u8(0xFE).u32(v & 0xFFFFFFFFL).u32(v >>> 32);
        }

        P str(byte[] s) {
            lenenc(s.length);
            b.write(s, 0, s.length);
            return this;
        }

        P str(String s) {
            return str(s.getBytes(StandardCharsets.UTF_8));
        }

        P raw(String s) {
            byte[] x = s.getBytes(StandardCharsets.UTF_8);
            b.write(x, 0, x.length);
            return this;
        }

        ByteBuffer buf() {
            return ByteBuffer.wrap(b.toByteArray());
        }
    }

    static ByteBuffer columnDef(String name, int type, int flags) {
        return new P().str("def").str("k0db").str("t").str("t").str(name).str(name).lenenc(0x0c).u16(33).u32(20)
                .u8(type).u16(flags).u8(0).u16(0).buf();
    }

    static ByteBuffer eof() {
        return new P().u8(0xFE).u16(0).u16(0x0002).buf();
    }

    static ByteBuffer ok(long affected) {
        return new P().u8(0x00).lenenc(affected).lenenc(0).u16(0x0002).u16(0).buf();
    }

    private static List<String> decode(ByteBuffer... packets) {
        Recorded r = new Recorded();
        MysqlPackets.Decoder d = new MysqlPackets.Decoder(r);
        for (ByteBuffer p : packets) {
            d.accept(p);
        }
        return r.events;
    }

    // -------------------------------------------------------------------------------------------------- cases

    @Test
    public void testOkOfAStatementWithoutResult() {
        Assertions.assertEquals(List.of("end OK 3"), decode(ok(3)));
    }

    @Test
    public void testErrWithSqlState() {
        ByteBuffer err = new P().u8(0xFF).u16(1064).raw("#42000").raw("Getting syntax error").buf();
        Assertions.assertEquals(List.of("end ERR 1064 42000 Getting syntax error"), decode(err));
        ByteBuffer noState = new P().u8(0xFF).u16(1105).raw("no state").buf();
        Assertions.assertEquals(List.of("end ERR 1105 null no state"), decode(noState));
    }

    @Test
    public void testResultSetWithEof() {
        List<String> events = decode(new P().lenenc(2).buf(), columnDef("a", 3, 0), columnDef("b", 253, 1), eof(),
                new P().str("1").str("x").buf(), new P().str("2").str("").buf(), eof());
        Assertions.assertEquals(List.of("columns a:3:0 b:253:1", "row [1] [x]", "row [2] []", "end EOF"), events);
    }

    @Test
    public void testNullCell() {
        List<String> events = decode(new P().lenenc(2).buf(), columnDef("a", 3, 0), columnDef("b", 3, 0), eof(),
                new P().u8(0xFB).str("7").buf(), new P().str("8").u8(0xFB).buf(), eof());
        Assertions.assertEquals(List.of("columns a:3:0 b:3:0", "row NULL [7]", "row [8] NULL", "end EOF"), events);
    }

    @Test
    public void testDeprecatedEofResultSet() {
        // CLIENT_DEPRECATE_EOF: no EOF after the column definitions; the end is an OK packet starting with 0xFE
        ByteBuffer okAsEof = new P().u8(0xFE).lenenc(0).lenenc(0).u16(0x0002).u16(0).buf();
        List<String> events = decode(new P().lenenc(1).buf(), columnDef("a", 3, 0), new P().str("5").buf(), okAsEof);
        Assertions.assertEquals(List.of("columns a:3:0", "row [5]", "end EOF"), events);
    }

    @Test
    public void testARowStartingWithFeIsARow() {
        // a cell of 0xFE length-encoded length (8 bytes) followed by the text: longer than 9 bytes, so a row
        byte[] text = "0123456789".getBytes(StandardCharsets.UTF_8);
        ByteBuffer row = new P().u8(0xFE).u32(text.length).u32(0).raw("0123456789").buf();
        List<String> events = decode(new P().lenenc(1).buf(), columnDef("a", 253, 0), eof(), row, eof());
        Assertions.assertEquals(List.of("columns a:253:0", "row [0123456789]", "end EOF"), events);
    }

    @Test
    public void testLongCellsUseMultiByteLengths() {
        String s300 = "x".repeat(300);
        String s70000 = "y".repeat(70_000);
        List<String> events = decode(new P().lenenc(2).buf(), columnDef("a", 252, 0), columnDef("b", 252, 0), eof(),
                new P().str(s300).str(s70000).buf(), eof());
        Assertions.assertEquals(List.of("columns a:252:0 b:252:0", "row [" + s300 + "] [" + s70000 + "]", "end EOF"),
                events);
    }

    @Test
    public void testErrorInTheMiddleOfTheRows() {
        ByteBuffer err = new P().u8(0xFF).u16(1064).raw("#HY000").raw("query cancelled").buf();
        List<String> events = decode(new P().lenenc(1).buf(), columnDef("a", 3, 0), eof(), new P().str("1").buf(),
                err);
        Assertions.assertEquals(List.of("columns a:3:0", "row [1]", "end ERR 1064 HY000 query cancelled"), events);
    }

    @Test
    public void testTwoResultsInARow() {
        List<String> events = decode(new P().lenenc(1).buf(), columnDef("a", 3, 0), eof(), new P().str("1").buf(),
                eof(), ok(0));
        Assertions.assertEquals(List.of("columns a:3:0", "row [1]", "end EOF", "end OK 0"), events);
    }

    @Test
    public void testColumnDefinitionFields() {
        Recorded r = new Recorded();
        MysqlPackets.Decoder d = new MysqlPackets.Decoder(r);
        d.accept(new P().lenenc(1).buf());
        d.accept(columnDef("c", 246, 0x0001 | 0x0020));
        MysqlPackets.ColumnDef c = r.columns.get(0);
        Assertions.assertEquals("k0db", c.schema);
        Assertions.assertEquals("t", c.table);
        Assertions.assertEquals(246, c.type);
        Assertions.assertEquals(33, c.charset);
        Assertions.assertEquals(20, c.length);
        Assertions.assertFalse(c.nullable());
    }

    @Test
    public void testTheBufferIsNotConsumed() {
        ByteBuffer p = ok(1);
        decode(p);
        Assertions.assertEquals(0, p.position());
    }
}
