// Test stand-in for the patched thirdparty Ryu: shortest closest digits (correctly rounded "%.*e" search),
// printed in the ryu.patch layout (plain for exponent -4..15 / -4..7, otherwise d.ddde+XX).
#pragma once
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cmath>
#include <string>
inline int fake_ryu(double v, bool is_float, char* out) {
  int mx = is_float ? 9 : 17; char t[64]; int n = 1;
  auto rt = [&](const char* c) { return is_float ? (std::strtof(c, nullptr) == (float)std::fabs(v)) : (std::strtod(c, nullptr) == std::fabs(v)); };
  for (; n <= mx; ++n) { std::snprintf(t, sizeof t, "%.*e", n - 1, std::fabs(v));
    if (rt(t)) break;
    // exact ties round half-even in printf; the other neighbour may round-trip
    std::string m; const char* q = t; for (; *q != 'e'; ++q) if (*q != '.') m += *q; int ex = std::atoi(q + 1) - (n - 1);
    unsigned long long M = std::stoull(m); bool hit = false;
    for (unsigned long long c : {M + 1, M - 1}) { char u[64]; std::snprintf(u, sizeof u, "%llue%d", c, ex);
      if (rt(u)) { double dv = std::strtod(u, nullptr); std::snprintf(t, sizeof t, "%.*e", n - 1, dv); if (!rt(t)) { std::string cs = std::to_string(c); std::snprintf(t, sizeof t, "%c.%se%d", cs[0], cs.substr(1).c_str(), ex + (int)cs.size() - 1);} hit = true; break; } }
    if (hit) break; }
  if (n > mx) { n = mx; std::snprintf(t, sizeof t, "%.*e", n - 1, std::fabs(v)); }
  std::string ds; const char* p = t; for (; *p && *p != 'e'; ++p) if (*p != '.') ds += *p;
  int exp = std::atoi(p + 1); while (ds.size() > 1 && ds.back() == '0') ds.pop_back();
  int olength = (int)ds.size(); std::string r = v < 0 ? "-" : "";
  int hi = is_float ? 7 : 15;
  if (exp >= -4 && exp <= hi) {
    if (exp < 0) { r += "0."; r += std::string(-exp - 1, '0'); r += ds; }
    else if (exp + 1 >= olength) { r += ds; r += std::string(exp + 1 - olength, '0'); }
    else { r += ds.substr(0, exp + 1); r += "."; r += ds.substr(exp + 1); }
  } else {
    r += ds[0]; if (olength > 1) { r += "."; r += ds.substr(1); }
    char e[8]; std::snprintf(e, sizeof e, "e%c%02d", exp < 0 ? '-' : '+', std::abs(exp)); r += e;
  }
  std::memcpy(out, r.data(), r.size()); return (int)r.size();
}
inline int d2s_buffered_n(double f, char* result) { return fake_ryu(f, false, result); }
inline int f2s_buffered_n(float f, char* result) { return fake_ryu(f, true, result); }
