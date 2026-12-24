package dev.pocketllama.photo;

import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Full-tree oracle for host tests without android.util.JsonReader.
 * AndroidGalleryRegression exercises the production streaming reader on ART. */
final class PageMetadata {
    static JSONObject read(byte[] bytes,boolean withText)throws Exception{
        JSONObject page=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
        page.remove("lines");
        page.remove("analysis");
        if(!withText)page.remove("text");
        return page;
    }
}
