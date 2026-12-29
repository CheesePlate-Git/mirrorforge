package de.cheeseplate.mirrorforge.shared.model;

import java.util.UUID;

/**
 * A Litematica placement shared with every player on one server (what Syncmatica did).
 * Stored as JSON on the server and sent to clients the same way.
 */
public final class SharedPlacement {
	public String id = UUID.randomUUID().toString();
	public String name = "";
	/** File name shown to players, e.g. "iron-farm.litematic". */
	public String fileName = "";
	/** SHA-256 of the file; the server stores the file under this name. */
	public String sha256 = "";
	public long size;
	public String dimension = "minecraft:overworld";
	public int[] origin = new int[3];
	/** Minecraft Rotation name: NONE, CLOCKWISE_90, CLOCKWISE_180, COUNTERCLOCKWISE_90. */
	public String rotation = "NONE";
	/** Minecraft Mirror name: NONE, LEFT_RIGHT, FRONT_BACK. */
	public String mirror = "NONE";
	public String owner = "";
	public String ownerUuid = "";
	public long created;
	public long modified;

	/** Position, rotation and mirror as text, to notice changes. */
	public String spot() {
		return origin[0] + "," + origin[1] + "," + origin[2] + "," + rotation + "," + mirror;
	}

	public SharedPlacement copy() {
		SharedPlacement c = new SharedPlacement();
		c.id = id;
		c.name = name;
		c.fileName = fileName;
		c.sha256 = sha256;
		c.size = size;
		c.dimension = dimension;
		c.origin = origin.clone();
		c.rotation = rotation;
		c.mirror = mirror;
		c.owner = owner;
		c.ownerUuid = ownerUuid;
		c.created = created;
		c.modified = modified;
		return c;
	}
}
