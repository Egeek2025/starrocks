#pragma once
#include <iostream>
#include <sstream>
#include <vector>
#include <functional>
struct T_ { static std::vector<std::pair<const char*, std::function<void()>>>& all(){ static std::vector<std::pair<const char*, std::function<void()>>> v; return v; } };
inline int g_fail = 0;
struct R_ { R_(const char* n, std::function<void()> f){ T_::all().push_back({n,f}); } };
#define TEST(a,b) static void a##_##b(); static R_ r_##a##_##b(#a "." #b, a##_##b); static void a##_##b()
struct Sink { bool ok; ~Sink(){} template<class X> Sink& operator<<(const X& x){ if(!ok) std::cerr<<x; return *this;} };
#define EXPECT_EQ(a,b) Sink{(a)==(b)} << ((a)==(b) ? "" : (std::cerr<<"FAIL " #a " vs " #b " : ["<<(a)<<"] ["<<(b)<<"] ", ++g_fail, "\n"))
#define EXPECT_LE(a,b) Sink{(a)<=(b)} << ((a)<=(b) ? "" : (++g_fail, "FAIL LE\n"))
int main(){ for(auto& t: T_::all()){ t.second(); std::cout<<"ran "<<t.first<<"\n";} std::cout<<"failures="<<g_fail<<"\n"; return g_fail; }
#define ASSERT_TRUE(x) if(!(x)){ ++g_fail; std::cerr<<"FAIL " #x "\n"; return; }
#define EXPECT_TRUE(x) if(!(x)){ ++g_fail; std::cerr<<"FAIL " #x "\n"; }
#define EXPECT_FALSE(x) if((x)){ ++g_fail; std::cerr<<"FAIL !" #x "\n"; }
