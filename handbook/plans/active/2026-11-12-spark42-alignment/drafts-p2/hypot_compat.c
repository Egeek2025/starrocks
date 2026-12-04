/* glibc 2.35 added a new default version of hypot() (the BE binary built on
 * Ubuntu 22.04 references hypot@GLIBC_2.35), and Rocky Linux 9 ships glibc
 * 2.34, which does not provide that version. This shim answers the versioned
 * reference with the same semantics, so the performance host can run the
 * artifact built here without rebuilding the backend. Scaled sqrt, no overflow.
 * Built into be/lib/libhypot_compat.so and preloaded through be.conf. */
#include <math.h>

double hypot(double x, double y);

double hypot(double x, double y) {
    x = fabs(x);
    y = fabs(y);
    if (x < y) {
        double t = x;
        x = y;
        y = t;
    }
    if (x == 0.0) {
        return 0.0;
    }
    if (y == 0.0) {
        return x;
    }
    double r = y / x;
    return x * sqrt(1.0 + r * r);
}
