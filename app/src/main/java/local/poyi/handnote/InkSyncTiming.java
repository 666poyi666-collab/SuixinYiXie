package local.poyi.handnote;

/** Uptime deadlines for local files only. Transport and remote receipts are independent. */
final class InkSyncTiming {
    private static final long MIB=1024L*1024L;
    private InkSyncTiming(){}

    // Short trailing debounce, plus a fixed deadline for a continuous run.
    // A very large journal must not cause a whole-document rewrite every stroke.
    static long saveAt(long now,long firstEdit,long lastWrite,long bytes){
        boolean large=bytes<0||bytes>20*MIB;
        boolean medium=bytes>4*MIB;
        long quiet=large?700:medium?500:350;
        long maximum=large?6000:medium?4000:3000;
        long spacing=large?2600:medium?1400:750;
        long due=Math.min(now+quiet,firstEdit+maximum);
        if(lastWrite>0)due=Math.max(due,lastWrite+spacing);
        return Math.max(now,due);
    }

    static int poll(boolean reading){return reading?1200:6000;}
    static int notifyDelay(boolean reading){return reading?180:850;}
    static int retryDelay(int failures){return failures<2?0:failures==2?2400:6000;}
}
