package dev.astralrecord.server.feature.challenge.boss.selenea;

/** Per-connection/actor carrier state. Do not send a packed pose before the custom Witch is in tracking. */
public final class SeleneaBedrockRetrack {
    private static final long NONE = Long.MIN_VALUE;
    private boolean tracked;
    private boolean ready;
    private long lastPose = NONE;

    /** The initial native spawn has already been sent; the projection adapter knows which carrier was selected. */
    public void initial(boolean packedCarrier) {
        this.tracked=true;
        this.ready=packedCarrier;
        this.lastPose=NONE;
    }

    public void untrack() {
        tracked=false;
        ready=false;
        lastPose=NONE;
    }

    /** Reuse the existing combat entity ID: remove, re-spawn the right carrier, then send the current pose. */
    public Action update(boolean nowReady,long pose,Delivery delivery) {
        if(!tracked) return Action.NONE;
        if(nowReady!=ready) {
            if(!delivery.replayCarrier(nowReady)) return Action.RETRY;
            ready=nowReady;
            lastPose=NONE;
        }
        if(!ready || pose==lastPose) return Action.NONE;
        if(!delivery.sendPose(pose)) return Action.RETRY;
        lastPose=pose;
        return Action.POSE;
    }

    public interface Delivery {
        boolean replayCarrier(boolean packed);
        boolean sendPose(long value);
    }

    public enum Action { NONE, RETRY, POSE }
}
