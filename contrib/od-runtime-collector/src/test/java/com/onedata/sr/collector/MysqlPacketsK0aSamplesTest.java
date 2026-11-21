// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * The second set of decoder cases (AGENTS.md "测试先行" 4): the packets the FE really wrote in K0a, captured by the
 * probe's channel and kept unchanged under {@code src/test/resources/k0a/} (see the README there). The expected values
 * come from the statements (the literals inserted or selected) and from the MySQL protocol constants, not from the
 * decoder's own output in the K0 report. Revert item K9 (0xFB not read as NULL) turns
 * {@link #testNullCells} and {@link #testTheTypesTable} red.
 */
public class MysqlPacketsK0aSamplesTest {

    // MySQL column types (include/field_types.h)
    private static final int TINY = 1;
    private static final int SHORT = 2;
    private static final int LONG = 3;
    private static final int FLOAT = 4;
    private static final int DOUBLE = 5;
    private static final int LONGLONG = 8;
    private static final int DATE = 10;
    private static final int DATETIME = 12;
    private static final int NEWDECIMAL = 246;
    private static final int BLOB = 252;
    private static final int VAR_STRING = 253;
    private static final int STRING = 254;
    private static final int BINARY_CHARSET = 63;
    private static final int UTF8_CHARSET = 33;

    /** The packets of one sample file: "index TAB length TAB hex" lines, "#" lines skipped, lengths checked. */
    static List<ByteBuffer> packets(String name) throws IOException {
        List<ByteBuffer> out = new ArrayList<>();
        InputStream in = MysqlPacketsK0aSamplesTest.class.getClassLoader().getResourceAsStream("k0a/" + name);
        Assertions.assertNotNull(in, "test resource k0a/" + name);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t", -1);
                Assertions.assertEquals(3, f.length, line);
                Assertions.assertEquals(out.size(), Integer.parseInt(f[0]), "packet index in " + name);
                byte[] b = HexFormat.of().parseHex(f[2]);
                Assertions.assertEquals(Integer.parseInt(f[1]), b.length, "packet length in " + name);
                out.add(ByteBuffer.wrap(b));
            }
        }
        return out;
    }

    /** Raw cells and ends, so that binary cells are compared as bytes. */
    static final class Captured implements MysqlPackets.Listener {
        final List<MysqlPackets.ColumnDef> columns = new ArrayList<>();
        final List<List<byte[]>> rows = new ArrayList<>();
        final List<MysqlPackets.End> ends = new ArrayList<>();

        @Override
        public void onColumns(List<MysqlPackets.ColumnDef> cols) {
            columns.addAll(cols);
        }

        @Override
        public void onRow(List<byte[]> cells) {
            rows.add(cells);
        }

        @Override
        public void onEnd(MysqlPackets.End end) {
            ends.add(end);
        }
    }

    static Captured decode(String name) throws IOException {
        Captured c = new Captured();
        MysqlPackets.Decoder d = new MysqlPackets.Decoder(c);
        for (ByteBuffer p : packets(name)) {
            d.accept(p);
        }
        return c;
    }

    private static void assertColumn(MysqlPackets.ColumnDef c, String name, int type, int charset, long length,
                                     int decimals) {
        Assertions.assertEquals(name, c.name);
        Assertions.assertEquals(type, c.type, name);
        Assertions.assertEquals(charset, c.charset, name);
        Assertions.assertEquals(length, c.length, name);
        Assertions.assertEquals(decimals, c.decimals, name);
        Assertions.assertEquals(0, c.flags, name + ": the FE sets no flags, NOT_NULL included");
        Assertions.assertTrue(c.nullable(), name);
        Assertions.assertEquals("", c.schema, name);
        Assertions.assertEquals("", c.table, name);
    }

    private static void assertText(String expected, byte[] cell) {
        Assertions.assertNotNull(cell, expected);
        Assertions.assertEquals(expected, new String(cell, StandardCharsets.UTF_8));
    }

    private static void assertOneEof(Captured c) {
        Assertions.assertEquals(1, c.ends.size());
        Assertions.assertEquals(MysqlPackets.EndKind.EOF, c.ends.get(0).kind);
    }

    @Test
    public void testSelect() throws IOException {
        // select 1 as a, 'x' as b, 1.5 as c: column count, 3 definitions, EOF, one row, EOF (no CLIENT_DEPRECATE_EOF)
        Captured c = decode("select.packets");
        Assertions.assertEquals(3, c.columns.size());
        assertColumn(c.columns.get(0), "a", TINY, BINARY_CHARSET, 4, 0);
        assertColumn(c.columns.get(1), "b", VAR_STRING, UTF8_CHARSET, 192, 0);
        assertColumn(c.columns.get(2), "c", NEWDECIMAL, BINARY_CHARSET, 6, 1);
        Assertions.assertEquals(1, c.rows.size());
        assertText("1", c.rows.get(0).get(0));
        assertText("x", c.rows.get(0).get(1));
        assertText("1.5", c.rows.get(0).get(2));
        assertOneEof(c);
    }

    @Test
    public void testNullCells() throws IOException {
        // select null as n, cast(null as int) as i, '' as e, cast(null as varchar) as s: NULL is 0xFB, '' is length 0
        Captured c = decode("null.packets");
        Assertions.assertEquals(4, c.columns.size());
        assertColumn(c.columns.get(0), "n", TINY, BINARY_CHARSET, 1, 0);
        assertColumn(c.columns.get(1), "i", LONG, BINARY_CHARSET, 11, 0);
        Assertions.assertEquals(1, c.rows.size());
        List<byte[]> row = c.rows.get(0);
        Assertions.assertNull(row.get(0));
        Assertions.assertNull(row.get(1));
        Assertions.assertArrayEquals(new byte[0], row.get(2));
        Assertions.assertNull(row.get(3));
        assertOneEof(c);
    }

    @Test
    public void testTheTypesTable() throws IOException {
        Captured c = decode("types-table.packets");
        Assertions.assertEquals(9, c.columns.size());
        assertColumn(c.columns.get(0), "id", LONG, BINARY_CHARSET, 11, 0);
        assertColumn(c.columns.get(1), "b", TINY, BINARY_CHARSET, 1, 0);           // BOOLEAN
        assertColumn(c.columns.get(2), "l", STRING, UTF8_CHARSET, 40, 0);          // LARGEINT
        assertColumn(c.columns.get(3), "d", NEWDECIMAL, BINARY_CHARSET, 42, 9);    // DECIMAL(38, 9)
        assertColumn(c.columns.get(4), "dt", DATETIME, BINARY_CHARSET, 19, 0);
        assertColumn(c.columns.get(5), "bin", BLOB, BINARY_CHARSET, 192, 0);       // VARBINARY
        assertColumn(c.columns.get(6), "j", STRING, UTF8_CHARSET, 60, 0);          // JSON
        assertColumn(c.columns.get(7), "a", STRING, UTF8_CHARSET, 60, 0);          // ARRAY<INT>
        assertColumn(c.columns.get(8), "m", STRING, UTF8_CHARSET, 60, 0);          // MAP<INT, STRING>
        Assertions.assertEquals(3, c.rows.size());

        List<byte[]> r1 = c.rows.get(0);
        assertText("1", r1.get(0));
        assertText("1", r1.get(1));
        assertText("170141183460469231731687303715884105727", r1.get(2));
        assertText("12345678901234567890.123456789", r1.get(3));
        assertText("2026-11-21 12:34:56", r1.get(4));
        Assertions.assertArrayEquals(new byte[] {0x00, (byte) 0xFF, 0x10}, r1.get(5));
        assertText("{\"a\": [1, null], \"s\": \"x\"}", r1.get(6));
        assertText("[1,null,3]", r1.get(7));
        assertText("{1:\"a\",2:null}", r1.get(8));

        List<byte[]> r2 = c.rows.get(1);
        assertText("0", r2.get(1));
        assertText("-170141183460469231731687303715884105728", r2.get(2));
        assertText("-0.000000001", r2.get(3));
        assertText("0001-01-01 00:00:00", r2.get(4));
        Assertions.assertArrayEquals(new byte[0], r2.get(5));
        assertText("\"null\"", r2.get(6));                                     // parse_json('null')
        assertText("[]", r2.get(7));
        assertText("{}", r2.get(8));

        List<byte[]> r3 = c.rows.get(2);
        assertText("3", r3.get(0));
        for (int i = 1; i < 9; i++) {
            Assertions.assertNull(r3.get(i), "column " + i + " of row 3 is NULL");
        }
        assertOneEof(c);
    }

    @Test
    public void testTheCastTypes() throws IOException {
        Captured c = decode("types-cast.packets");
        Assertions.assertEquals(9, c.columns.size());
        assertColumn(c.columns.get(0), "CAST(1 AS TINYINT)", TINY, BINARY_CHARSET, 4, 0);
        assertColumn(c.columns.get(1), "CAST(1 AS SMALLINT)", SHORT, BINARY_CHARSET, 6, 0);
        assertColumn(c.columns.get(2), "CAST(1 AS BIGINT)", LONGLONG, BINARY_CHARSET, 20, 0);
        assertColumn(c.columns.get(3), "CAST(1.5 AS FLOAT)", FLOAT, BINARY_CHARSET, 12, 31);   // 31: not fixed
        assertColumn(c.columns.get(4), "CAST(1.5 AS DOUBLE)", DOUBLE, BINARY_CHARSET, 22, 31);
        assertColumn(c.columns.get(5), "CAST('2026-11-21' AS DATE)", DATE, BINARY_CHARSET, 10, 0);
        assertColumn(c.columns.get(6), "CAST(1 AS DECIMAL64(10,2))", NEWDECIMAL, BINARY_CHARSET, 14, 2);
        assertColumn(c.columns.get(7), "CAST('x' AS CHAR(3))", VAR_STRING, UTF8_CHARSET, 192, 0);
        assertColumn(c.columns.get(8), "named_struct('a', 1, 'b', 'x')", STRING, UTF8_CHARSET, 60, 0);
        Assertions.assertEquals(1, c.rows.size());
        String[] expected = {"1", "1", "1", "1.5", "1.5", "2026-11-21", "1.00", "x", "{\"a\":1,\"b\":\"x\"}"};
        for (int i = 0; i < expected.length; i++) {
            assertText(expected[i], c.rows.get(0).get(i));
        }
        assertOneEof(c);
    }

    @Test
    public void testAnalyzerError() throws IOException {
        Captured c = decode("error-unknown-table.packets");
        Assertions.assertTrue(c.columns.isEmpty());
        Assertions.assertTrue(c.rows.isEmpty());
        Assertions.assertEquals(1, c.ends.size());
        MysqlPackets.End e = c.ends.get(0);
        Assertions.assertEquals(MysqlPackets.EndKind.ERR, e.kind);
        Assertions.assertEquals(5502, e.errorCode);
        Assertions.assertEquals("42602", e.sqlState);
        Assertions.assertEquals("Getting analyzing error. Detail message: Unknown table 'k0db.no_such_table'.",
                e.message);
    }

    @Test
    public void testSyntaxError() throws IOException {
        Captured c = decode("error-syntax.packets");
        Assertions.assertEquals(1, c.ends.size());
        MysqlPackets.End e = c.ends.get(0);
        Assertions.assertEquals(MysqlPackets.EndKind.ERR, e.kind);
        Assertions.assertEquals(1064, e.errorCode);
        Assertions.assertEquals("HY000", e.sqlState);
        Assertions.assertTrue(e.message.startsWith("Getting syntax error at line 1, column 0. Detail message: "
                + "Unexpected input 'selec'"), e.message);
    }

    @Test
    public void testAnArithmeticErrorIsANullResult() throws IOException {
        // select cast('abc' as int) + 1/0 is not an error in StarRocks: one DOUBLE column, one NULL row
        Captured c = decode("error-null-arith.packets");
        Assertions.assertEquals(1, c.columns.size());
        Assertions.assertEquals(DOUBLE, c.columns.get(0).type);
        Assertions.assertEquals(1, c.rows.size());
        Assertions.assertNull(c.rows.get(0).get(0));
        assertOneEof(c);
    }

    @Test
    public void testInsertOk() throws IOException {
        // insert into k0db.k0_dml values (1), (2): one OK packet, affected rows 2 (the info text carries the label)
        Captured c = decode("dml-insert.packets");
        Assertions.assertTrue(c.columns.isEmpty());
        Assertions.assertEquals(1, c.ends.size());
        Assertions.assertEquals(MysqlPackets.EndKind.OK, c.ends.get(0).kind);
        Assertions.assertEquals(2, c.ends.get(0).affectedRows);
    }
}
