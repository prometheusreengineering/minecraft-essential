package ing.prometheusreengineer.minecraft.essential.util;

import gg.essential.lib.gson.Gson;
import gg.essential.lib.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.StringWriter;
import java.lang.reflect.Type;

/**
 * minecraft-lib's GsonUtil with Essential's relocated Gson, which is the one that knows Essential's types.
 */
public class GsonUtil {
    private static final Gson GSON = new Gson();

    /** Serializes with 4-space indent (one element per line, no trailing newline). */
    public static String toPrettyString(Object src, Type type) throws IOException {
        StringWriter writer = new StringWriter();
        try (JsonWriter jsonWriter = new JsonWriter(writer)) {
            jsonWriter.setIndent("    "); // GsonBuilder.setPrettyPrinting is 2 space by default
            GSON.toJson(src, type, jsonWriter);
        }
        return writer.toString();
    }
}
