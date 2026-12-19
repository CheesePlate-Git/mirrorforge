package de.cheeseplate.mirrorforge.shared.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import java.util.ArrayList;
import java.util.List;

/**
 * JSON used for library requests from survival to the mirror over MirrorLink.
 *
 * <p>Request ops: {@code data}, {@code action}, {@code download}. Every request carries the
 * player (uuid, name, admin) so the mirror applies the same permissions as for local players.
 */
public final class LibraryWire {
	public static final String OP_DATA = "data";
	public static final String OP_ACTION = "action";
	public static final String OP_DOWNLOAD = "download";
	/** {@code action} that deletes a whole project zone on the mirror, like the ✕ button there. */
	public static final String ACTION_DELETE_ZONE = "delete-zone";

	private LibraryWire() {
	}

	public record Request(PlayerRef who, String action, List<String> args, String project, int version, String part) {
	}

	public static String request(PlayerRef who, String action, List<String> args, String project, int version, String part) {
		JsonObject o = new JsonObject();
		o.addProperty("uuid", who.uuid());
		o.addProperty("name", who.name());
		o.addProperty("admin", who.admin());
		o.addProperty("action", action == null ? "" : action);
		JsonArray a = new JsonArray();
		for (String arg : args) {
			a.add(arg);
		}
		o.add("args", a);
		o.addProperty("project", project == null ? "" : project);
		o.addProperty("version", version);
		o.addProperty("part", part == null ? "" : part);
		return o.toString();
	}

	public static Request parseRequest(String json) {
		JsonObject o = JsonParser.parseString(json).getAsJsonObject();
		List<String> args = new ArrayList<>();
		for (JsonElement e : o.getAsJsonArray("args")) {
			args.add(e.getAsString());
		}
		String part = o.get("part").getAsString();
		return new Request(new PlayerRef(o.get("uuid").getAsString(), o.get("name").getAsString(), o.get("admin").getAsBoolean()),
			o.get("action").getAsString(), args, o.get("project").getAsString(), o.get("version").getAsInt(), part.isEmpty() ? null : part);
	}

	public static String message(String text) {
		JsonObject o = new JsonObject();
		o.addProperty("message", text);
		return o.toString();
	}

	public static String readMessage(String json) {
		JsonObject o = JsonParser.parseString(json).getAsJsonObject();
		if (o.has("error")) {
			return "!" + o.get("error").getAsString();
		}
		return o.has("message") ? o.get("message").getAsString() : "";
	}

	public static String error(String text) {
		JsonObject o = new JsonObject();
		o.addProperty("error", text);
		return o.toString();
	}

	public static String downloadHeader(LibraryBackend.Download d) {
		JsonObject o = new JsonObject();
		if (d.error() != null) {
			o.addProperty("error", d.error());
		}
		o.addProperty("fileName", d.fileName());
		o.addProperty("folder", d.folder());
		o.addProperty("sha256", d.sha256());
		return o.toString();
	}

	public static LibraryBackend.Download readDownload(String json, byte[] data) {
		JsonObject o = JsonParser.parseString(json).getAsJsonObject();
		if (o.has("error")) {
			return LibraryBackend.Download.failed(o.get("error").getAsString());
		}
		return new LibraryBackend.Download(null, o.get("fileName").getAsString(), o.get("folder").getAsString(),
			o.get("sha256").getAsString(), data);
	}

	public static LibraryData readData(String json) {
		JsonObject o = JsonParser.parseString(json).getAsJsonObject();
		if (o.has("error")) {
			LibraryData d = new LibraryData();
			d.libraryOnline = false;
			d.message = o.get("error").getAsString();
			return d;
		}
		return LibraryData.fromJson(json);
	}
}
