public class V {
  static void d(String lit, double v) { System.out.printf("        {0x%016xULL, \"%s\"}, // %s%n", Double.doubleToRawLongBits(v), Double.toString(v), lit); }
  static void f(String lit, float v) { System.out.printf("        {0x%08xU, \"%s\"}, // %s%n", Float.floatToRawIntBits(v), Float.toString(v), lit); }
  public static void main(String[] a) {
    System.out.println("// java " + System.getProperty("java.version"));
    d("0.0",0.0); d("-0.0",-0.0); d("NaN",Double.NaN); d("+Inf",Double.POSITIVE_INFINITY); d("-Inf",Double.NEGATIVE_INFINITY);
    d("1.0",1.0); d("-1.0",-1.0); d("1.5",1.5); d("0.1",0.1); d("0.3",0.3); d("100.0",100.0); d("-123.456",-123.456);
    d("123456789.0",123456789.0); d("2707772172257312768.0",2707772172257312768.0); d("1.0E23",1.0E23); d("4.35E-5",4.35E-5);
    d("1.0E7",1.0E7); d("9999999.0",9999999.0); d("9999999.999999998",9999999.999999998); d("1.0000000000000002E7", Math.nextUp(1.0E7));
    d("0.001",0.001); d("9.99E-4",9.99E-4); d("prev(0.001)",Math.nextDown(0.001)); d("0.002",0.002); d("1.0E-5",1.0E-5);
    d("2^53",9007199254740992.0); d("2^53-1",9007199254740991.0); d("2^53+2",9007199254740994.0); d("2^54",18014398509481984.0); d("2^63",9223372036854775808.0); d("1.0E16",1.0E16); d("1.0E17",1.0E17); d("1.0E21",1.0E21); d("1.0E22",1.0E22);
    d("Double.MIN_VALUE",Double.MIN_VALUE); d("2*MIN_VALUE",2*Double.MIN_VALUE); d("Double.MIN_NORMAL",Double.MIN_NORMAL); d("prev(MIN_NORMAL)",Math.nextDown(Double.MIN_NORMAL)); d("Double.MAX_VALUE",Double.MAX_VALUE); d("-Double.MAX_VALUE",-Double.MAX_VALUE);
    d("Math.PI",Math.PI); d("Math.E",Math.E); d("1.0E300",1.0E300); d("1.0E-300",1.0E-300);
    d("8.41E21",8.41E21); d("5.0E22",5.0E22); d("4.8726570057E288",4.8726570057E288); d("2.82879384806159E17",2.82879384806159E17); d("1.387364135037754E18",1.387364135037754E18); d("1.45800632428665E17",1.45800632428665E17); d("9.999999999999998E16",9.999999999999998E16); d("2.004168360008973E-292",2.004168360008973E-292);
    f("0.0f",0.0f); f("-0.0f",-0.0f); f("NaN",Float.NaN); f("+Inf",Float.POSITIVE_INFINITY); f("-Inf",Float.NEGATIVE_INFINITY);
    f("0.1f",0.1f); f("1.0E10f",1.0E10f); f("1.0f",1.0f); f("1.0E7f",1.0E7f); f("9999999.0f",9999999.0f); f("0.001f",0.001f); f("9.99E-4f",9.99E-4f);
    f("Float.MAX_VALUE",Float.MAX_VALUE); f("Float.MIN_VALUE",Float.MIN_VALUE); f("Float.MIN_NORMAL",Float.MIN_NORMAL); f("16777216f",16777216f); f("16777217f->",16777217f); f("0.3f",0.3f); f("123456.79f",123456.79f); f("1.0E-10f",1.0E-10f); f("-2.5f",-2.5f); f("3.3333333f",10f/3f);
    // float non-shortest search
    java.util.Random r = new java.util.Random(4511638); int found=0;
    for (int i=0; i<5000000 && found<4; i++) { float x = Float.intBitsToFloat(r.nextInt() & 0x7fffffff); if (Float.isNaN(x)||Float.isInfinite(x)) continue; String s = Float.toString(x); String m = s.split("E")[0].replace(".","").replaceAll("^0+","").replaceAll("0+$","");
      if (m.length() >= 9) { f("nonshortest-search", x); found++; } }
  }
}
