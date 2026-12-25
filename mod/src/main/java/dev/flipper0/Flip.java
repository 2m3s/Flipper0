package dev.flipper0;

import java.util.List;

/** One flip as the Flipper0 server sends it. Boxed numbers are null when the server has no data yet. */
public final class Flip {
    public String id = "";
    public long at;
    public String item = "";
    public String key = "";
    public String tier = "";
    public long cost;
    public long target;
    public long profit;
    public double percent;
    /** LBIN (under the next cheapest BIN) or MEDIAN (under the recent median sale). */
    public String source = "";
    public Long lowestBin;
    public Long median;
    public double volume;
    public Integer volatility;
    public Double sellDays;
    public Integer ageDays;
    public List<String> details = List.of();
    /** At or over your priority profit (set by the server from your filter). */
    public boolean priority;
}
