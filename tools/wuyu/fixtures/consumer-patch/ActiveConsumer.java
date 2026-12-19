package fixture;

public class ActiveConsumer {
    public String sequence;
    public void setSequence(long value) { sequence = CurrentUtil.sequence(value); }
    public void ambiguous(long value) { sequence = CurrentUtil.sequence(value) + CurrentTwin.sequence(value); }
    public void noUtility(long value) { sequence = Long.toString(value); }
}
