package fixture;

// Compile with javac --release 8, then Android D8. The test resource is compiler-produced DEX.
public class ParserFixture implements java.util.function.Supplier<String> {
    public static final String ORPHAN = "not-an-instruction-reference";
    public String first;
    public String second;
    public int count;
    public String get() { return "anchor\u0000\ud83d\ude80"; }
    public String read() { return first; }
    public void write(String value) { second = value; count = -7; }
    public String call() { write("literal-argument"); return read(); }
    public float fraction() { return 0.5f; }
    public int[] payload() { return new int[] { 0x001a, 0x12345678, 3, 9, 17, 257 }; }
    public int sparse(int input) {
        switch(input) { case -100: return 1; case 500: return 2; case 1000000: return 3; default: return 0; }
    }
    public int packed(int input) {
        switch(input) { case 3: return 7; case 4: return 12; case 5: return 22; default: return -1; }
    }
}
