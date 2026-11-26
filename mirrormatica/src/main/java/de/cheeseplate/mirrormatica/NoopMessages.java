package de.cheeseplate.mirrormatica;

import fi.dy.masa.malilib.gui.Message;
import fi.dy.masa.malilib.gui.interfaces.IMessageConsumer;

/** Swallows Litematica's GUI messages when we change placements from code. */
final class NoopMessages implements IMessageConsumer {
	static final NoopMessages INSTANCE = new NoopMessages();

	@Override
	public void addMessage(Message.MessageType type, String messageKey, Object... args) {
	}

	@Override
	public void addMessage(Message.MessageType type, int lifeTime, String messageKey, Object... args) {
	}
}
