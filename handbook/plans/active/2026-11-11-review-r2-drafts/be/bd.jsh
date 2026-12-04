import java.math.BigDecimal;
double a = new BigDecimal("1826743936415.3446539329363937500726731").doubleValue();
double b = new BigDecimal("832158770456299476.15").doubleValue();
System.out.println(Double.toString(a) + " " + Long.toHexString(Double.doubleToRawLongBits(a)) + " " + new BigDecimal(a).toPlainString());
System.out.println(Double.toString(b) + " " + Long.toHexString(Double.doubleToRawLongBits(b)) + " " + new BigDecimal(b).toPlainString());
double a2 = 18267439364153446539329363937500726731.0 / 1e25; System.out.println(Long.toHexString(Double.doubleToRawLongBits(a2)) + " " + Double.toString(a2));
double b2 = 83215877045629947615.0 / 100.0; System.out.println(Long.toHexString(Double.doubleToRawLongBits(b2)) + " " + Double.toString(b2));
double c = new BigDecimal("12345.678").doubleValue(); System.out.println(Long.toHexString(Double.doubleToRawLongBits(c)) + " " + c);
double e = new BigDecimal("0.1000000000000000000000000000000000000").doubleValue(); System.out.println(Long.toHexString(Double.doubleToRawLongBits(e)) + " " + e);
double f = new BigDecimal("-99999999999999999999999999999999999999").doubleValue(); System.out.println(Long.toHexString(Double.doubleToRawLongBits(f)) + " " + f);
double g = new BigDecimal("9007199254740993").doubleValue(); System.out.println(Long.toHexString(Double.doubleToRawLongBits(g)) + " " + g);
double h = new BigDecimal("0.00000000000000000000000000000000000001").doubleValue(); System.out.println(Long.toHexString(Double.doubleToRawLongBits(h)) + " " + h);
/exit
