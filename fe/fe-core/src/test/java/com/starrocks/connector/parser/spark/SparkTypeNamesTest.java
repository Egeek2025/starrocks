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
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.NullType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.StringType;
import com.starrocks.type.StructField;
import com.starrocks.type.StructType;
import com.starrocks.type.TypeFactory;
import com.starrocks.type.VarbinaryType;
import com.starrocks.type.VarcharType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

/**
 * The Spark {@code simpleString} mapping of StarRocks types; the expected values were measured on Spark 3.5.2 and
 * 4.2.0 (research/evidence-p2/out-ty-s42.txt, out-ty2-s42.txt).
 */
public class SparkTypeNamesTest {
    @Test
    public void testScalarTypes() {
        Assertions.assertEquals("tinyint", SparkTypeNames.simpleString(IntegerType.TINYINT));
        Assertions.assertEquals("smallint", SparkTypeNames.simpleString(IntegerType.SMALLINT));
        Assertions.assertEquals("int", SparkTypeNames.simpleString(IntegerType.INT));
        Assertions.assertEquals("bigint", SparkTypeNames.simpleString(IntegerType.BIGINT));
        Assertions.assertEquals("float", SparkTypeNames.simpleString(FloatType.FLOAT));
        Assertions.assertEquals("double", SparkTypeNames.simpleString(FloatType.DOUBLE));
        Assertions.assertEquals("decimal(2,1)",
                SparkTypeNames.simpleString(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 2, 1)));
        Assertions.assertEquals("decimal(38,10)",
                SparkTypeNames.simpleString(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 10)));
        Assertions.assertEquals("string", SparkTypeNames.simpleString(VarcharType.VARCHAR));
        Assertions.assertEquals("string", SparkTypeNames.simpleString(StringType.STRING));
        Assertions.assertEquals("string", SparkTypeNames.simpleString(TypeFactory.createCharType(3)));
        Assertions.assertEquals("binary", SparkTypeNames.simpleString(VarbinaryType.VARBINARY));
        Assertions.assertEquals("boolean", SparkTypeNames.simpleString(BooleanType.BOOLEAN));
        Assertions.assertEquals("date", SparkTypeNames.simpleString(DateType.DATE));
        Assertions.assertEquals("timestamp", SparkTypeNames.simpleString(DateType.DATETIME));
        Assertions.assertEquals("void", SparkTypeNames.simpleString(NullType.NULL));
        // a type Spark does not have keeps its StarRocks name, in lower case
        Assertions.assertEquals("largeint", SparkTypeNames.simpleString(IntegerType.LARGEINT));
    }

    @Test
    public void testComplexTypes() {
        Assertions.assertEquals("array<int>", SparkTypeNames.simpleString(new ArrayType(IntegerType.INT)));
        Assertions.assertEquals("array<void>", SparkTypeNames.simpleString(new ArrayType(NullType.NULL)));
        Assertions.assertEquals("map<string,int>",
                SparkTypeNames.simpleString(new MapType(VarcharType.VARCHAR, IntegerType.INT)));
        Assertions.assertEquals("map<void,void>",
                SparkTypeNames.simpleString(new MapType(NullType.NULL, NullType.NULL)));
        StructType named = new StructType(new java.util.ArrayList<>(Arrays.asList(
                new StructField("a", IntegerType.INT), new StructField("b", VarcharType.VARCHAR))));
        Assertions.assertEquals("struct<a:int,b:string>", SparkTypeNames.simpleString(named));
        StructType anonymous = new StructType(new java.util.ArrayList<>(Arrays.asList(
                new StructField("col1", IntegerType.INT), new StructField("col2", VarcharType.VARCHAR))));
        Assertions.assertEquals("struct<col1:int,col2:string>", SparkTypeNames.simpleString(anonymous));
        // the nested case measured on Spark: array<map<string,array<int>>>
        ArrayType nested = new ArrayType(new MapType(VarcharType.VARCHAR, new ArrayType(IntegerType.INT)));
        Assertions.assertEquals("array<map<string,array<int>>>", SparkTypeNames.simpleString(nested));
        Assertions.assertEquals("array<struct<a:decimal(5,2)>>",
                SparkTypeNames.simpleString(new ArrayType(new StructType(new java.util.ArrayList<>(Arrays.asList(
                        new StructField("a", TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 5, 2))))))));
    }
}
