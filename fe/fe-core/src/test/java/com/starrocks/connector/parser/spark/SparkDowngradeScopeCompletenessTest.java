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

import com.google.common.reflect.ClassPath;
import com.starrocks.sql.ast.StatementBase;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The allow list of the Spark dialect downgrade fails closed only if every statement class is classified on purpose
 * (sr-dialect-downgrade): each concrete {@link StatementBase} class of the AST packages is in exactly one set of
 * {@link SparkDowngradeScope}, and each listed name is such a class. A statement class added later makes this test
 * fail until it is put in {@code MANAGEMENT} (it holds no query, no write and computes no value) or in
 * {@code QUERIES_AND_WRITES}.
 */
public class SparkDowngradeScopeCompletenessTest {
    private static final String[] PACKAGES = {"com.starrocks.sql.ast", "com.starrocks.connector.parser.spark"};

    private static List<Set<String>> sets() {
        return List.of(SparkDowngradeScope.MANAGEMENT, SparkDowngradeScope.DEFINITIONS,
                SparkDowngradeScope.CHECKED, SparkDowngradeScope.QUERIES_AND_WRITES);
    }

    private static Set<Class<?>> concreteStatementClasses() throws IOException {
        ClassLoader loader = SparkDowngradeScopeCompletenessTest.class.getClassLoader();
        ClassPath classPath = ClassPath.from(loader);
        Set<Class<?>> result = new HashSet<>();
        for (String pkg : PACKAGES) {
            for (ClassPath.ClassInfo info : classPath.getTopLevelClassesRecursive(pkg)) {
                Class<?> top;
                try {
                    top = Class.forName(info.getName(), false, loader);
                } catch (ClassNotFoundException | LinkageError e) {
                    continue;
                }
                collect(top, result);
            }
        }
        return result;
    }

    private static void collect(Class<?> clazz, Set<Class<?>> result) {
        if (StatementBase.class.isAssignableFrom(clazz) && !Modifier.isAbstract(clazz.getModifiers())
                && !clazz.isInterface() && !clazz.isAnonymousClass()) {
            result.add(clazz);
        }
        Class<?>[] nested;
        try {
            nested = clazz.getDeclaredClasses();
        } catch (LinkageError e) {
            return;
        }
        for (Class<?> inner : nested) {
            collect(inner, result);
        }
    }

    @Test
    public void testEveryStatementClassIsClassifiedOnce() throws IOException {
        Set<Class<?>> classes = concreteStatementClasses();
        // the scan found the AST: a broken scan must not pass as "nothing to classify"
        Assertions.assertTrue(classes.size() > 200, "statement classes found: " + classes.size());
        Set<String> unclassified = new TreeSet<>();
        Set<String> twice = new TreeSet<>();
        for (Class<?> clazz : classes) {
            int count = 0;
            for (Set<String> set : sets()) {
                if (set.contains(clazz.getName())) {
                    count++;
                }
            }
            if (count == 0) {
                unclassified.add(clazz.getName());
            } else if (count > 1) {
                twice.add(clazz.getName());
            }
        }
        Assertions.assertTrue(unclassified.isEmpty(), "statement classes without a downgrade decision, add each "
                + "to SparkDowngradeScope.MANAGEMENT, DEFINITIONS or QUERIES_AND_WRITES: " + unclassified);
        Assertions.assertTrue(twice.isEmpty(), "statement classes in more than one set: " + twice);
    }

    @Test
    public void testEveryListedNameIsAConcreteStatementClass() {
        ClassLoader loader = SparkDowngradeScopeCompletenessTest.class.getClassLoader();
        List<String> wrong = new ArrayList<>();
        for (Set<String> set : sets()) {
            for (String name : set) {
                try {
                    Class<?> clazz = Class.forName(name, false, loader);
                    if (!StatementBase.class.isAssignableFrom(clazz) || Modifier.isAbstract(clazz.getModifiers())) {
                        wrong.add(name);
                    }
                } catch (ClassNotFoundException e) {
                    wrong.add(name);
                }
            }
        }
        Assertions.assertTrue(wrong.isEmpty(), "not a concrete statement class: " + wrong);
    }
}
