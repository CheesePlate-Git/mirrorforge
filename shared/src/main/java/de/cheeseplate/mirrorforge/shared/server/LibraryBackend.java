package de.cheeseplate.mirrorforge.shared.server;

import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Access to the library. On the mirror it is local; on survival every call goes over MirrorLink
 * to the mirror, which is why everything is asynchronous.
 */
public interface LibraryBackend {
	/** Library and project data for the menu or the chat list. */
	CompletableFuture<LibraryData> data(PlayerRef who);

	/**
	 * Changes something in the library.
	 *
	 * @param op   {@code share}, {@code unshare}, {@code describe} or {@code delete}
	 * @param args arguments of the operation, starting with the project name
	 * @return a message for the player; starts with "!" if it is an error
	 */
	CompletableFuture<String> action(PlayerRef who, String op, List<String> args);

	/** Reads one file of the library; {@code version} 0 = latest, {@code part} null = whole file. */
	CompletableFuture<Download> download(PlayerRef who, String project, int version, String part);

	/**
	 * A downloaded file, or an error message.
	 *
	 * @param folder sub folder for the client, normally the project name
	 */
	record Download(String error, String fileName, String folder, String sha256, byte[] data) {
		public static Download failed(String error) {
			return new Download(error, "", "", "", new byte[0]);
		}
	}
}
