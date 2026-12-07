package ru.SocialMoods.SWorldEdit.utils;

import ru.SocialMoods.SWorldEdit.SWorldEdit;
import java.util.concurrent.TimeUnit;

/** Soft time budget: a single core call cannot be preempted. */
public final class TickBudget {
    private TickBudget() { }
    public static final int DEFAULT_MILLIS = 10;
    /** A cap on cells per tick only; the time budget is the effective limit. */
    public static final int DEFAULT_BLOCKS = 65536;

    public static long deadline(String setting) {
        var plugin=SWorldEdit.get();
        int millis=plugin==null?DEFAULT_MILLIS:plugin.getConfig().getInt(setting,DEFAULT_MILLIS);
        if(millis<1)throw new IllegalArgumentException(setting+" must be positive");
        return System.nanoTime()+limit(TimeUnit.MILLISECONDS.toNanos(millis));
    }

    /** Shrinks the budget while the server is already behind. */
    public static long limit(long nanos) {
        var plugin=SWorldEdit.get();
        if(plugin==null || plugin.getServer()==null)return nanos;
        if(plugin.getServer().getTicksPerSecond()>=plugin.getConfig().getDouble("performance.busy-tps",18))return nanos;
        return Math.min(nanos,TimeUnit.MILLISECONDS.toNanos(Math.max(1,plugin.getConfig().getInt("performance.busy-tick-millis",3))));
    }
}
