package io.github.almostfelix.replaymcp.model;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/** Remembers per replay which skins the players wear and what their faces do. The recordings themselves are never changed. */
public final class Looks {
    private final Path file;

    public Looks(Path file) {
        this.file = file;
    }

    /** The skins chosen for a replay, by player name (upper and lower case are the same). */
    public Map<String, SkinChoice> skins(String replay) throws IOException {
        Map<String, SkinChoice> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        JsonObject skins = object(object(read(), replay), "skins");
        for (Map.Entry<String, JsonElement> entry : skins.entrySet()) {
            SkinChoice choice = entry.getValue().isJsonObject() ? SkinChoice.fromJson(entry.getValue().getAsJsonObject()) : null;
            if (choice != null) {
                result.put(entry.getKey(), choice);
            }
        }
        return result;
    }

    public void saveSkins(String replay, Map<String, SkinChoice> skins) throws IOException {
        JsonObject json = new JsonObject();
        skins.forEach((player, choice) -> json.add(player, choice.toJson()));
        save(replay, "skins", json);
    }

    /** What the faces do in a replay, by player name (upper and lower case are the same). */
    public Map<String, FacePlan> faces(String replay) throws IOException {
        Map<String, FacePlan> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        JsonObject faces = object(object(read(), replay), "faces");
        for (Map.Entry<String, JsonElement> entry : faces.entrySet()) {
            try {
                if (entry.getValue().isJsonObject()) {
                    result.put(entry.getKey(), FacePlan.fromJson(entry.getValue().getAsJsonObject()));
                }
            } catch (IllegalArgumentException e) {
                throw new IOException(file.getFileName() + ": face of " + entry.getKey() + ": " + e.getMessage(), e);
            }
        }
        return result;
    }

    public void saveFaces(String replay, Map<String, FacePlan> faces) throws IOException {
        JsonObject json = new JsonObject();
        faces.forEach((player, plan) -> json.add(player, plan.toJson()));
        save(replay, "faces", json);
    }

    private void save(String replay, String part, JsonObject json) throws IOException {
        JsonObject root = read();
        JsonObject look = object(root, replay);
        if (json.isEmpty()) {
            look.remove(part);
        } else {
            look.add(part, json);
        }
        if (look.isEmpty()) {
            root.remove(replay);
        } else {
            root.add(replay, look);
        }
        write(root);
    }

    private JsonObject read() throws IOException {
        if (!Files.exists(file)) {
            return new JsonObject();
        }
        try {
            JsonElement json = JsonParser.parseString(Files.readString(file));
            if (json.isJsonObject()) {
                return json.getAsJsonObject();
            }
        } catch (JsonParseException e) {
            throw new IOException(file.getFileName() + " is not valid JSON; fix or delete it", e);
        }
        throw new IOException(file.getFileName() + " is not a JSON object; fix or delete it");
    }

    private void write(JsonObject root) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, new GsonBuilder().serializeNulls().setPrettyPrinting().disableHtmlEscaping().create().toJson(root));
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private static JsonObject object(JsonObject parent, String key) {
        JsonElement child = parent.get(key);
        return child != null && child.isJsonObject() ? child.getAsJsonObject() : new JsonObject();
    }
}
