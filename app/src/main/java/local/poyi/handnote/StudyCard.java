package local.poyi.handnote;

import java.util.*;
import com.google.gson.JsonObject;

/** A single optimistic edit session. Its original source, state and journal head never drift. */
final class StudyCard {
    final SubjectCatalog.Item item;
    final String title, prompt, answer, status, hint, image, answerImage;
    final List<StudyAction> actions;
    final boolean canWrite;
    final String version, base, previous;
    final JsonObject context;
    final Object owner;
    String draftVersion;
    String retryBody, retryIntent;

    StudyCard(SubjectCatalog.Item item, String prompt, String answer, String hint,
              List<StudyAction> actions, String version, String base, String previous,
              JsonObject context, Object owner) {
        this.item=item; title=item.title; this.prompt=prompt; this.answer=answer;
        status=item.data.status.label; this.hint=hint;
        image=item.data.image; answerImage=item.data.answerImage;
        this.actions=Collections.unmodifiableList(actions);
        canWrite=item.data.type.equals("math") && actions.stream().anyMatch(a->a.rating);
        this.version=version; this.base=base; this.previous=previous;
        this.context=context; this.owner=owner;
    }
}
