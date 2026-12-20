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


if __name__ == "__main__":
    unittest.main()
