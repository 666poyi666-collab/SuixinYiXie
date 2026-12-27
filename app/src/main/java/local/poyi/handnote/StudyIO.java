package local.poyi.handnote;

import java.io.IOException;
import java.util.List;

/** No API for updating or deleting a source. Missing differs from present but unreadable. */
interface StudyIO {
    String read(String path,int limit) throws IOException;
    List<String> list(String folder) throws IOException;
    /** Volatile hint from the last directory listing. Missing metadata forces verification. */
    default String stamp(String path) { return null; }
    void publish(String digest,String raw) throws IOException;
    byte[] picture(StudyBiology.Picture image) throws IOException;
}
