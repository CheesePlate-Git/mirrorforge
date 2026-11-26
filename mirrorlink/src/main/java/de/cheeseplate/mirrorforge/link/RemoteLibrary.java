package de.cheeseplate.mirrorforge.link;

import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import de.cheeseplate.mirrorforge.shared.server.LibraryBackend;
import de.cheeseplate.mirrorforge.shared.server.LibraryWire;
import de.cheeseplate.mirrorforge.shared.server.PlayerRef;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** The library as seen from survival: every request goes over MirrorLink to the mirror. */
final class RemoteLibrary implements LibraryBackend {
	private final Supplier<LinkClient> client;

	RemoteLibrary(Supplier<LinkClient> client) {
		this.client = client;
	}

	@Override
	public CompletableFuture<LibraryData> data(PlayerRef who) {
		LinkClient c = client.get();
		if (c == null || !c.isConnected()) {
			return CompletableFuture.completedFuture(offline());
		}
		return c.libraryRequest(LibraryWire.OP_DATA, LibraryWire.request(who, "", List.of(), "", 0, null))
			.thenApply(answer -> LibraryWire.readData(answer.json()))
			.exceptionally(e -> offline());
	}

	@Override
	public CompletableFuture<String> action(PlayerRef who, String op, List<String> args) {
		LinkClient c = client.get();
		if (c == null || !c.isConnected()) {
			return CompletableFuture.completedFuture("!The mirror is not connected, so the library cannot be changed right now.");
		}
		return c.libraryRequest(LibraryWire.OP_ACTION, LibraryWire.request(who, op, args, "", 0, null))
			.thenApply(answer -> LibraryWire.readMessage(answer.json()))
			.exceptionally(e -> "!The mirror did not answer. Try again in a moment.");
	}

	@Override
	public CompletableFuture<Download> download(PlayerRef who, String project, int version, String part) {
		LinkClient c = client.get();
		if (c == null || !c.isConnected()) {
			return CompletableFuture.completedFuture(Download.failed("The mirror is not connected, so nothing can be downloaded right now."));
		}
		return c.libraryRequest(LibraryWire.OP_DOWNLOAD, LibraryWire.request(who, "", List.of(), project, version, part))
			.thenApply(answer -> LibraryWire.readDownload(answer.json(), answer.data()))
			.exceptionally(e -> Download.failed("The mirror did not answer. Try again in a moment."));
	}

	private static LibraryData offline() {
		LibraryData data = new LibraryData();
		data.role = Payloads.ROLE_SURVIVAL;
		data.libraryOnline = false;
		data.message = "The mirror is not connected right now, so the library is not available. Shared placements are still shown, but cannot be changed.";
		return data;
	}
}
