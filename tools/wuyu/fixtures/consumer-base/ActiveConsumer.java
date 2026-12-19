package fixture;

public class ActiveConsumer {
    public String sequence;
    public void setSequence(long value) { sequence = OldUtil.sequence(value); }
}
