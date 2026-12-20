#!/usr/bin/env python3
"""Tests for the replay error-class parsing (batch 31 fix7c)."""
import unittest

import classify
import replay


class ErrorClassTest(unittest.TestCase):
    def testLegacyTempClassIsParsed(self):
        msg = "Expr evaluate meet error: [_LEGACY_ERROR_TEMP_2000] Illegal input for day of week: xx.: BE:11001"
        m = replay.ERROR_CLASS.search(msg)
        self.assertIsNotNone(m)
        self.assertEqual("_LEGACY_ERROR_TEMP_2000", m.group(1))
        self.assertEqual("_LEGACY_ERROR_TEMP_2000", classify._err_class(msg))

    def testDottedClassStillParsed(self):
        msg = "Getting analyzing error. Detail message: [DATATYPE_MISMATCH.RANGE_FRAME_INVALID_TYPE] bad."
        self.assertEqual("DATATYPE_MISMATCH.RANGE_FRAME_INVALID_TYPE",
                         replay.ERROR_CLASS.search(msg).group(1))
        self.assertEqual("DATATYPE_MISMATCH.RANGE_FRAME_INVALID_TYPE", classify._err_class(msg))


class MapOrderTest(unittest.TestCase):
    """higher-order-functions:28 in replay-b31fix7c: same map values printed in different key order."""

    def testMapKeyOrderIsIgnored(self):
        typ = "map<bigint,bigint>"
        self.assertTrue(replay.same_value("{10:5,12:6,8:4}", "{8:4,10:5,12:6}", typ))
        self.assertFalse(replay.same_value("{10:5,12:6,8:4}", "{8:4,10:6,12:6}", typ))

    def testTransformKeysRowsMatch(self):
        spark = ["{10:5,12:6,8:4}", "{2:1,4:2,6:3}"]
        sr = ["{2:1,4:2,6:3}", "{8:4,10:5,12:6}"]
        self.assertTrue(replay.same_rows(spark, sr, ["map<bigint,bigint>"], ordered=False))


if __name__ == "__main__":
    unittest.main()
