package de.cheeseplate.mirrorforge.shared.model;

import java.util.ArrayList;
import java.util.List;

/**
 * A zone as Mirrormatica sends it from a Litematica area selection: create it, or replace the
 * box and parts of an existing zone with the same name. Plain Gson class.
 */
public final class ZoneEdit {
	public static final String KIND_PROJECT = "project";
	public static final String KIND_AREA = "area";

	public String name = "";
	/** {@link #KIND_PROJECT} (exportable, may have parts) or {@link #KIND_AREA} (only protected). */
	public String kind = KIND_PROJECT;
	/** The zone box; null means "the box around all parts". */
	public int[] min;
	public int[] max;
	public List<Part> parts = new ArrayList<>();

	public static final class Part {
		public String name = "";
		public int order;
		public int[] min = new int[3];
		public int[] max = new int[3];
	}
}
