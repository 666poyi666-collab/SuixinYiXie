package local.poyi.handnote;

/** An action belongs to a single open card. The UI should never construct one from text. */
final class StudyAction {
    final String id, label, hint;
    final boolean needsText, rating;
    StudyAction(String id, String label, String hint, boolean needsText, boolean rating) {
        this.id=id; this.label=label; this.hint=hint; this.needsText=needsText; this.rating=rating;
    }
}
