package fixture;

public class ShadowOwner {
    public volatile String shared;
    public String secondOnly;

    public String target() { return "second-target"; }
    public String same() { shared = "second-write"; return target(); }
    public String secondCaller() { return target(); }
    public String secondRead() { return shared; }
    public void secondWrite() { shared = "second-update"; }
    public String secondOnlyMethod() { return "second-only"; }
}
