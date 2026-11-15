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


package com.starrocks.sql.optimizer.operator.scalar;

import com.google.common.base.Objects;
import com.google.common.collect.Lists;
import com.starrocks.sql.optimizer.base.ColumnRefSet;
import com.starrocks.type.Type;

import java.util.List;
import java.util.stream.Collectors;

import static com.starrocks.sql.optimizer.operator.OperatorType.COLLECTION_ELEMENT;

public class CollectionElementOperator extends ArgsScalarOperator {
    private boolean isCheckOutOfBounds = false;
    // Spark dialect: the kind of array access that selects the backend error class (0 for StarRocks semantics).
    private int sparkArrayAccess = 0;

    public CollectionElementOperator(Type type, ScalarOperator arrayOperator, ScalarOperator subscriptOperator,
                                     boolean isCheckOutOfBounds) {
        this(type, arrayOperator, subscriptOperator, isCheckOutOfBounds, 0);
    }

    public CollectionElementOperator(Type type, ScalarOperator arrayOperator, ScalarOperator subscriptOperator,
                                     boolean isCheckOutOfBounds, int sparkArrayAccess) {
        super(COLLECTION_ELEMENT, type);
        this.arguments.add(arrayOperator);
        this.arguments.add(subscriptOperator);
        this.isCheckOutOfBounds = isCheckOutOfBounds;
        this.sparkArrayAccess = sparkArrayAccess;
        incrDepth(arguments);
    }

    public boolean isCheckOutOfBounds() {
        return isCheckOutOfBounds;
    }

    public int getSparkArrayAccess() {
        return sparkArrayAccess;
    }

    @Override
    public boolean isNullable() {
        return true;
    }

    @Override
    public String toString() {
        return arguments.stream().map(ScalarOperator::toString).collect(Collectors.joining(","));
    }

    @Override
    public ColumnRefSet getUsedColumns() {
        ColumnRefSet used = new ColumnRefSet();
        for (ScalarOperator child : arguments) {
            used.union(child.getUsedColumns());
        }
        return used;
    }

    @Override
    public ScalarOperator clone() {
        CollectionElementOperator operator = (CollectionElementOperator) super.clone();
        // Deep copy here
        List<ScalarOperator> newArguments = Lists.newArrayList();
        this.arguments.forEach(p -> newArguments.add(p.clone()));
        operator.arguments = newArguments;
        operator.isCheckOutOfBounds = isCheckOutOfBounds;
        operator.sparkArrayAccess = sparkArrayAccess;
        return operator;
    }

    @Override
    public <R, C> R accept(ScalarOperatorVisitor<R, C> visitor, C context) {
        return  visitor.visitCollectionElement(this, context);
    }

    @Override
    public boolean equalsSelf(Object o) {
        if (!super.equalsSelf(o)) {
            return false;
        }
        CollectionElementOperator that = (CollectionElementOperator) o;
        return isCheckOutOfBounds == that.isCheckOutOfBounds && sparkArrayAccess == that.sparkArrayAccess;
    }

    @Override
    public int hashCodeSelf() {
        // A StarRocks access (sparkArrayAccess 0) keeps the hash it had before the Spark kinds existed, so the
        // iteration order of every hash container that holds such operators is unchanged for the other dialects.
        return sparkArrayAccess == 0 ? Objects.hashCode(opType) : Objects.hashCode(opType, sparkArrayAccess);
    }
}
