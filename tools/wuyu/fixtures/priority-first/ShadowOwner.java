package fixture;

public class ShadowOwner {
    public String shared;
    public String firstOnly;

    public final String target() { return "first-target"; }
    public String same() { shared = "first-write"; return target(); }
    public String firstCaller() { return target(); }
    public String firstRead() { return shared; }
    public void firstWrite() { shared = "first-update"; }
    public String firstOnlyMethod() { return "first-only"; }
}
