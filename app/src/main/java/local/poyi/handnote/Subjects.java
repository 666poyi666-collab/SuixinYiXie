package local.poyi.handnote;

/** Validate the scope reported in a sync receipt. */
final class Subjects {
    static int index(String subject) {
        for(int n=0;n<SubjectCatalog.SUBJECTS.length;n++) if(SubjectCatalog.SUBJECTS[n].equals(subject))return n;
        return -1;
    }
}
