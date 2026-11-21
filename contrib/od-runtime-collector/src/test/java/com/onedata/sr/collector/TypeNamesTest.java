// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * SR1 item 3 (K0b F4): type_name of result columns without an analyzed type. The SHOW cases decode the K0a packets
 * of SHOW PROCESSLIST and SHOW RUNNING QUERIES (src/test/resources/k0a, unchanged captures).
 */
public class TypeNamesTest {

    private static List<String> names(String sample) throws IOException {
        MysqlPacketsK0aSamplesTest.Captured c = new MysqlPacketsK0aSamplesTest.Captured();
        MysqlPackets.Decoder d = new MysqlPackets.Decoder(c);
        for (ByteBuffer p : MysqlPacketsK0aSamplesTest.packets(sample)) {
            d.accept(p);
        }
        List<String> out = new ArrayList<>();
        for (MysqlPackets.ColumnDef col : c.columns) {
            out.add(col.name + ":" + TypeNames.fallback(col.type, col.charset));
        }
        return out;
    }

    @Test
    public void testShowProcesslist() throws IOException {
        Assertions.assertEquals(List.of("ServerName:varchar", "Id:bigint", "User:varchar", "Host:varchar", "Db:varchar",
                "Command:varchar", "ConnectionStartTime:varchar", "Time:int", "State:varchar", "Info:varchar",
                "IsPending:varchar", "Warehouse:varchar", "CNGroup:varchar", "Catalog:varchar", "QueryId:varchar"),
                names("show-processlist.packets"));
    }

    @Test
    public void testShowRunningQueries() throws IOException {
        List<String> n = names("show-running-queries.packets");
        Assertions.assertEquals(12, n.size());
        for (String s : n) {
            Assertions.assertTrue(s.endsWith(":varchar"), s);
        }
    }

    @Test
    public void testTheOtherCodes() {
        Assertions.assertEquals("tinyint", TypeNames.fallback(1, 63));
        Assertions.assertEquals("smallint", TypeNames.fallback(2, 63));
        Assertions.assertEquals("double", TypeNames.fallback(5, 63));
        Assertions.assertEquals("decimal", TypeNames.fallback(246, 63));
        Assertions.assertEquals("date", TypeNames.fallback(10, 63));
        Assertions.assertEquals("datetime", TypeNames.fallback(12, 63));
        Assertions.assertEquals("varbinary", TypeNames.fallback(252, 63));
        Assertions.assertEquals("varchar", TypeNames.fallback(252, 33));
        Assertions.assertEquals("char", TypeNames.fallback(254, 33));
        // never empty (C1: type_name 必填)
        Assertions.assertEquals("mysql_type_245", TypeNames.fallback(245, 33));
    }
}
