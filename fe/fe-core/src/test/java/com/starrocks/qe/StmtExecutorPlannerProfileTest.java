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

package com.starrocks.qe;

import com.starrocks.common.profile.Tracers;
import com.starrocks.common.util.RuntimeProfile;
import com.starrocks.common.util.UUIDUtil;
import mockit.Mock;
import mockit.MockUp;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ConcurrentModificationException;

/**
 * The planner profile that StmtExecutor logs for a failed query must not replace the error of the query (phase 2
 * batch 9 L9). The error branch runs in the finally block of the query execution; an exception thrown there (the
 * TimeWatcher race with the query-deploy thread threw ConcurrentModificationException with a null message) reached
 * the outer {@code catch (Throwable e)} of StmtExecutor, which set the query state to that message, and the client
 * got "Unknown error" instead of the error of the backend.
 *
 * <p>The case tests the extracted {@link StmtExecutor#logPlannerProfileOfFailedQuery}, not a whole failing query:
 * reaching the branch through {@code execute} needs a deployed plan whose coordinator fails, which the StmtExecutor
 * tests do not set up. The call site is the only statement of the branch, so the method is the whole of it; the
 * outer handler is reproduced by the catch below (red: drop the try/catch, H21).
 */
public class StmtExecutorPlannerProfileTest {

    @Test
    public void testFailedPlannerProfileKeepsTheQueryError() {
        new MockUp<Tracers>() {
            @Mock
            public void toRuntimeProfile(RuntimeProfile profile) {
                // what the unsynchronized TimeWatcher read threw: no message
                throw new ConcurrentModificationException();
            }
        };
        String error = "[CAST_INVALID_INPUT] The value 'x' of the type \"STRING\" cannot be cast to \"INT\"";
        ConnectContext context = new ConnectContext();
        context.setQueryId(UUIDUtil.genUUID());
        context.getState().setError(error);
        try {
            StmtExecutor.logPlannerProfileOfFailedQuery(context);
        } catch (Throwable e) {
            // StmtExecutor.execute: catch (Throwable e) sets the error of the query from the exception
            context.getState().setError(e.getMessage());
        }
        Assertions.assertTrue(context.getState().isError());
        Assertions.assertEquals(error, context.getState().getErrorMessage());
    }

    @Test
    public void testPlannerProfileOfAFailedQueryIsBuilt() {
        // the profile itself is still built and logged when the tracers can be read
        ConnectContext context = new ConnectContext();
        context.setQueryId(UUIDUtil.genUUID());
        context.getState().setError("failed");
        new MockUp<Tracers>() {
            @Mock
            public void toRuntimeProfile(RuntimeProfile profile) {
                profile.addInfoString("checked", "yes");
            }
        };
        Assertions.assertDoesNotThrow(() -> StmtExecutor.logPlannerProfileOfFailedQuery(context));
        Assertions.assertEquals("failed", context.getState().getErrorMessage());
    }
}
