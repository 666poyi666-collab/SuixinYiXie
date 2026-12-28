package local.poyi.handnote;

final class StudyStats {
    final int total, pending, received, applied, conflicts, invalid;
    final String latest,subject;
    final long latestTime;
    StudyStats(int total, int received, int applied, int conflicts, int invalid) {
        this(total,received,applied,conflicts,invalid,"","",0);
    }
    StudyStats(int total,int received,int applied,int conflicts,int invalid,String latest,String subject,long time){
        this.latest=latest;this.subject=subject;latestTime=time;
        this.total=total; this.received=received; this.applied=applied; this.conflicts=conflicts;
        this.invalid=invalid; pending=total-received-conflicts;
    }
}
