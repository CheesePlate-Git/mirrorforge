package de.cheeseplate.mirrorforge.shared.model;

import java.util.ArrayList;
import java.util.List;

/** A project zone as shown in the "My projects" tab. */
public final class ProjectView {
	public String name = "";
	/** {@code ZoneEdit.KIND_PROJECT} or {@code ZoneEdit.KIND_AREA}. */
	public String kind = ZoneEdit.KIND_PROJECT;
	public String owner = "";
	public String dimension = "";
	public int[] min = new int[3];
	public int[] max = new int[3];
	public List<Part> parts = new ArrayList<>();
	public int versions;
	/** Chunks whose survival state (the base for delta exports) has not arrived yet. */
	public int baseMissing;

	public static final class Part {
		public String name = "";
		public int order;
		public int[] min = new int[3];
		public int[] max = new int[3];
	}
}
