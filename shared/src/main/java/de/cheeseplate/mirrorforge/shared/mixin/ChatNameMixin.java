package de.cheeseplate.mirrorforge.shared.mixin;

import de.cheeseplate.mirrorforge.shared.server.chat.ChatBridge;
import net.minecraft.network.chat.ChatType;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Puts the server tag in front of the sender's name in normal chat. Only the name changes;
 * the signed message stays as it is, so chat reporting and signatures keep working.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ChatNameMixin {
	@ModifyArg(method = "broadcastChatMessage", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/players/PlayerList;broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V"),
		index = 2)
	private ChatType.Bound mirrorforge$tagName(ChatType.Bound bound) {
		return new ChatType.Bound(bound.chatType(), ChatBridge.decorateName(bound.name()), bound.targetName());
	}
}
