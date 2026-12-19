package fixture;

// Compiled into a separate DEX from ParserFixture to exercise reference ownership.
public class CrossDexCaller {
    public String invoke(ParserFixture target) { return target.call(); }
    public String read(ParserFixture target) { return target.first; }
    public void write(ParserFixture target, String value) { target.second = value; }
}
