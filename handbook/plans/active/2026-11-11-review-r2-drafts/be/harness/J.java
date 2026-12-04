import java.io.*;
public class J {
  public static void main(String[] a) throws Exception {
    BufferedReader r = new BufferedReader(new FileReader(a[1])); PrintWriter w = new PrintWriter(new BufferedWriter(new FileWriter(a[2])));
    String l; boolean dbl = a[0].equals("d");
    while ((l = r.readLine()) != null) {
      if (dbl) { long b = Long.parseUnsignedLong(l, 16); w.println(l + "\t" + Double.toString(Double.longBitsToDouble(b))); }
      else { int b = Integer.parseUnsignedInt(l, 16); w.println(l + "\t" + Float.toString(Float.intBitsToFloat(b))); }
    }
    w.close();
    System.out.println(System.getProperty("java.version"));
  }
}
