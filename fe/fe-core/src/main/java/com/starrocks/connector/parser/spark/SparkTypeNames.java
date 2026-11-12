// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.starrocks.connector.parser.spark;

import com.starrocks.type.ArrayType;
import com.starrocks.type.MapType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.StructField;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;

import java.util.Locale;

/**
 * The Spark {@code simpleString} of a StarRocks type, used by {@code typeof} in the Spark dialect.
 *
 * <p>The expected names are the measured Spark 3.5.2 and 4.2.0 outputs (they are the same in both versions):
 * integers {@code tinyint}/{@code smallint}/{@code int}/{@code bigint}, {@code float}/{@code double},
 * {@code decimal(p,s)}, every string type {@code string}, {@code binary}, {@code boolean}, {@code date},
 * {@code timestamp}, {@code void} for NULL, and {@code array<..>}, {@code map<..,..>},
 * {@code struct<name:..>} with a recursive element type. A type Spark does not have keeps its StarRocks name in
 * lower case, so the difference is visible instead of being reported as a Spark type.
 */
public final class SparkTypeNames {
    private SparkTypeNames() {
    }

    public static String simpleString(Type type) {
        if (type == null || type.isNull()) {
            return "void";
        }
        switch (type.getPrimitiveType()) {
            case TINYINT:
                return "tinyint";
            case SMALLINT:
                return "smallint";
            case INT:
                return "int";
            case BIGINT:
                return "bigint";
            case FLOAT:
                return "float";
            case DOUBLE:
                return "double";
            case DECIMALV2:
            case DECIMAL32:
            case DECIMAL64:
            case DECIMAL128:
            case DECIMAL256: {
                ScalarType scalar = (ScalarType) type;
                return "decimal(" + scalar.decimalPrecision() + "," + scalar.decimalScale() + ")";
            }
            case CHAR:
            case VARCHAR:
                return "string";
            case VARBINARY:
                return "binary";
            case BOOLEAN:
                return "boolean";
            case DATE:
                return "date";
            case DATETIME:
                return "timestamp";
            case NULL_TYPE:
                return "void";
            default:
                break;
        }
        if (type.isArrayType()) {
            return "array<" + simpleString(((ArrayType) type).getItemType()) + ">";
        }
        if (type.isMapType()) {
            MapType map = (MapType) type;
            return "map<" + simpleString(map.getKeyType()) + "," + simpleString(map.getValueType()) + ">";
        }
        if (type.isStructType()) {
            StringBuilder sb = new StringBuilder("struct<");
            boolean first = true;
            for (StructField field : ((StructType) type).getFields()) {
                if (!first) {
                    sb.append(',');
                }
                sb.append(field.getName()).append(':').append(simpleString(field.getType()));
                first = false;
            }
            return sb.append('>').toString();
        }
        return type.getPrimitiveType().toString().toLowerCase(Locale.ROOT);
    }
}
