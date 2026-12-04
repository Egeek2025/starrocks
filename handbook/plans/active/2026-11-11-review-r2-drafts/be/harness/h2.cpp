#include <cstdint>
#include <cstring>
#include <fstream>
#include <string>
#include "util/java_double_to_string.h"
int main(int argc, char** argv) {
  bool dbl = std::string(argv[1]) == "d"; auto mode = std::string(argv[4]) == "short" ? starrocks::DigitMode::SHORTEST : starrocks::DigitMode::JDK17;
  std::ifstream in(argv[2]); std::ofstream out(argv[3]); std::string l;
  while (std::getline(in, l)) { uint64_t b = std::stoull(l, nullptr, 16); std::string s;
    if (dbl) { double d; std::memcpy(&d, &b, 8); s = starrocks::java_double_to_string(d, mode); }
    else { uint32_t b32 = (uint32_t)b; float f; std::memcpy(&f, &b32, 4); s = starrocks::java_float_to_string(f, mode); }
    out << l << "\t" << s << "\n"; }
}
