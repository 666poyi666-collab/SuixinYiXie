package local.poyi.handnote;

final class StudyStats {
    final int total, pending, received, applied, conflicts, invalid;
    StudyStats(int total, int received, int applied, int conflicts, int invalid) {
        this.total=total; this.received=received; this.applied=applied; this.conflicts=conflicts;
        this.invalid=invalid; pending=total-received-conflicts;
    }
}
