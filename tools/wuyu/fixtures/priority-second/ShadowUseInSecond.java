package fixture;

/** This class stays active even when the ShadowOwner in its DEX is shadowed. */
public class ShadowUseInSecond {
    public String callTarget(ShadowOwner owner) { return owner.target(); }
    public String read(ShadowOwner owner) { return owner.shared; }
    public void write(ShadowOwner owner) { owner.shared = "external-write"; }
    public String callMissing(ShadowOwner owner) { return owner.secondOnlyMethod(); }
    public String readMissing(ShadowOwner owner) { return owner.secondOnly; }
}
