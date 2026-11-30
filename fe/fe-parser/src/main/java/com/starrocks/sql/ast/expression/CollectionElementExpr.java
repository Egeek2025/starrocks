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

package com.starrocks.sql.ast.expression;

import com.starrocks.sql.ast.AstVisitor;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.type.Type;

import java.util.Objects;

public class CollectionElementExpr extends Expr {

    // For trino and presto, access out of bound in map/array, it will throw error msg
    private final boolean checkIsOutOfBounds;

    // For Spark, array subscripts are 0-based. The analyzer shifts the subscript by one when the base is an array
    // (a map is left alone) and clears the flag, so analyzing the same node twice does not shift twice.
    private boolean zeroBasedSubscript = false;

    // For Spark element_at(array, index): the index is 1-based and a negative index counts from the end of the array,
    // index 0 is an error. The analyzer rewrites the subscript when the base is an array (a map is left alone) and
    // clears the flag, so analyzing the same node twice does not rewrite twice.
    private boolean sparkElementAt = false;

    // For Spark try_element_at(array, index): like element_at but a failed access returns NULL, so the analyzer
    // selects the TRY marker in both eval modes.
    private boolean sparkElementAtTry = false;

    // For Spark elt(index, e1, e2, ...): an out-of-range index raises in ANSI mode and returns NULL in legacy mode.
    private boolean sparkElt = false;

    // The kind of Spark array access that decides the backend error class. It holds the value of the optional
    // spark_array_access i8 field of TExprNode (batch3 contract, section 6); 0 means the StarRocks semantics. The
    // analyzer sets it when the base is an array and must not set checkIsOutOfBounds together with it.
    public static final int SPARK_ARRAY_ACCESS_NONE = 0;
    public static final int SPARK_ARRAY_ACCESS_SUBSCRIPT_ANSI = 1;
    public static final int SPARK_ARRAY_ACCESS_SUBSCRIPT_LEGACY = 2;
    public static final int SPARK_ARRAY_ACCESS_ELEMENT_AT_ANSI = 3;
    public static final int SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY = 4;
    public static final int SPARK_ARRAY_ACCESS_ELT_ANSI = 5;
    public static final int SPARK_ARRAY_ACCESS_ELT_LEGACY = 6;

    private int sparkArrayAccess = SPARK_ARRAY_ACCESS_NONE;

    public CollectionElementExpr(Expr expr, Expr subscript, boolean checkIsOutOfBounds) {
        super(NodePosition.ZERO);
        this.children.add(expr);
        this.children.add(subscript);
        this.checkIsOutOfBounds = checkIsOutOfBounds;
    }

    public CollectionElementExpr(Type type, Expr expr, Expr subscript, boolean checkIsOutOfBounds) {
        this(type, expr, subscript, checkIsOutOfBounds, NodePosition.ZERO);
    }

    public CollectionElementExpr(Type type, Expr expr, Expr subscript, boolean checkIsOutOfBounds, NodePosition pos) {
        super(pos);
        this.type = type;
        this.children.add(expr);
        this.children.add(subscript);
        this.checkIsOutOfBounds = checkIsOutOfBounds;
    }

    public CollectionElementExpr(CollectionElementExpr other) {
        super(other);
        this.checkIsOutOfBounds = other.checkIsOutOfBounds;
        this.zeroBasedSubscript = other.zeroBasedSubscript;
        this.sparkElementAt = other.sparkElementAt;
        this.sparkElementAtTry = other.sparkElementAtTry;
        this.sparkElt = other.sparkElt;
        this.sparkArrayAccess = other.sparkArrayAccess;
    }


    @Override
    public Expr clone() {
        return new CollectionElementExpr(this);
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitCollectionElementExpr(this, context);
    }

    @Override
    public boolean isSelfMonotonic() {
        boolean ret = true;
        for (Expr child : children) {
            ret &= child.isSelfMonotonic();
        }
        return ret;
    }

    public boolean isCheckIsOutOfBounds() {
        return checkIsOutOfBounds;
    }

    public boolean isZeroBasedSubscript() {
        return zeroBasedSubscript;
    }

    public void setZeroBasedSubscript(boolean zeroBasedSubscript) {
        this.zeroBasedSubscript = zeroBasedSubscript;
    }

    public boolean isSparkElementAt() {
        return sparkElementAt;
    }

    public void setSparkElementAt(boolean sparkElementAt) {
        this.sparkElementAt = sparkElementAt;
    }

    public boolean isSparkElementAtTry() {
        return sparkElementAtTry;
    }

    public void setSparkElementAtTry(boolean sparkElementAtTry) {
        this.sparkElementAtTry = sparkElementAtTry;
    }

    public boolean isSparkElt() {
        return sparkElt;
    }

    public void setSparkElt(boolean sparkElt) {
        this.sparkElt = sparkElt;
    }

    public int getSparkArrayAccess() {
        return sparkArrayAccess;
    }

    public void setSparkArrayAccess(int sparkArrayAccess) {
        this.sparkArrayAccess = sparkArrayAccess;
    }

    /**
     * The Spark access forms differ in their base (0 or 1) and in their error behavior, which the children do not
     * show: arr[1], element_at(arr, 1) and get(arr, 0) have the same children after the analysis. Expressions that
     * differ by the form are different expressions (GROUP BY matching, the expression mapping of the planner).
     * Native expressions have none of these flags set and compare as before.
     */
    @Override
    public boolean equalsWithoutChild(Object obj) {
        if (!super.equalsWithoutChild(obj)) {
            return false;
        }
        CollectionElementExpr other = (CollectionElementExpr) obj;
        return zeroBasedSubscript == other.zeroBasedSubscript
                && sparkElementAt == other.sparkElementAt
                && sparkElementAtTry == other.sparkElementAtTry
                && sparkElt == other.sparkElt
                && sparkArrayAccess == other.sparkArrayAccess;
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + Objects.hash(zeroBasedSubscript, sparkElementAt, sparkElementAtTry, sparkElt,
                sparkArrayAccess);
    }
}
