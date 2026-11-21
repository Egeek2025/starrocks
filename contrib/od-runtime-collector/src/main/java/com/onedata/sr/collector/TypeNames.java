// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

/**
 * C1 Column.type_name when the FE has no analyzed type for the result (SHOW and other non-query statements, K0a/K0b
 * F4): a StarRocks type name derived from the column definition. The packets of such results carry only these codes
 * (K0a samples: SHOW PROCESSLIST, SHOW RUNNING QUERIES use 253 VAR_STRING, 8 LONGLONG and 3 LONG), so the name is
 * the plain StarRocks type without width; precision and scale stay 0. An unknown code gets {@code mysql_type_<n>},
 * never an empty name (C1: type_name 必填).
 */
public final class TypeNames {
    private static final int BINARY_CHARSET = 63;

    private TypeNames() {
    }

    public static String fallback(int mysqlType, int charset) {
        switch (mysqlType) {
            case 1:
                return "tinyint";
            case 2:
                return "smallint";
            case 3:
            case 9:
                return "int";
            case 8:
                return "bigint";
            case 4:
                return "float";
            case 5:
                return "double";
            case 0:
            case 246:
                return "decimal";
            case 10:
                return "date";
            case 7:
            case 12:
                return "datetime";
            case 15:
            case 253:
                return "varchar";
            case 254:
                return "char";
            case 249:
            case 250:
            case 251:
            case 252:
                return charset == BINARY_CHARSET ? "varbinary" : "varchar";
            default:
                return "mysql_type_" + mysqlType;
        }
    }
}
