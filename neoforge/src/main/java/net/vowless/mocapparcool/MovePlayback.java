package net.vowless.mocapparcool;

import com.alrex.parcool.ParCool;
import com.alrex.parcool.api.action.ActionEntry;
import com.alrex.parcool.api.action.ContinuableAction;
import com.alrex.parcool.common.Parkourability;
import com.alrex.parcool.common.network.ActionGroupStatePacket;
import com.alrex.parcool.common.network.ActionStateSetPacket;
import com.alrex.parcool.common.network.PlayerActionPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.mt1006.mocap.api.v1.extension.MocapPositionTransformer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Sends moves of actors in the same packets ParCool uses for moves of players.
 * Nothing gets started on the server, because there it could hurt the actor or change its attributes.
 */
public class MovePlayback
{
	private static final Map<Player, Actor> actors = new HashMap<>();

	static void play(Player player, List<MoveState.Move> moves, MocapPositionTransformer transformer)
	{
		Actor actor = actors.get(player);
		if (actor == null)
		{
			actors.keySet().removeIf(Player::isRemoved);
			actors.put(player, actor = new Actor(player));
		}
		Packet packet = new Packet();

		Set<ActionEntry<?>> ended = new LinkedHashSet<>(actor.moves.keySet());
		moves.forEach((move) -> ended.remove(getEntry(move.id())));
		for (ActionEntry<?> entry : ended)
		{
			actor.moves.remove(entry);
			packet.add(ActionGroupStatePacket.Type.FINISH, entry, new byte[0]);
		}

		for (MoveState.Move move : moves)
		{
			ActionEntry<?> entry = getEntry(move.id());
			if (entry == null) { continue; } // from another version or an addon of ParCool

			byte[] data = MoveData.transform(actor.decoder, entry, move.data(), transformer);
			byte[] previousData = actor.moves.get(entry);
			boolean wasDoing = previousData != null;
			boolean start = move.started() || (move.doing() && !wasDoing);

			if (start)
			{
				if (wasDoing) { packet.add(ActionGroupStatePacket.Type.FINISH, entry, new byte[0]); }
				packet.add(ActionGroupStatePacket.Type.START, entry, data);
			}

			if (move.doing())
			{
				if (!start && !Arrays.equals(data, previousData)) { packet.add(ActionGroupStatePacket.Type.DATA, entry, data); }
				actor.moves.put(entry, data);
			}
			else
			{
				if ((wasDoing || start) && actor.decoder.get(entry) instanceof ContinuableAction) { packet.add(ActionGroupStatePacket.Type.FINISH, entry, data); }
				actor.moves.remove(entry);
			}
		}

		// it's sent at the end of the next tick, together with the position, like for real players
		if (!packet.isEmpty()) { ParCool.getActionProcessor().getActionSyncDepot().requestSync(player.getUUID(), packet.create(), false); }
	}

	/** Someone who comes closer or joins during a move only gets to know about it this way. */
	static void onStartTracking(Player player, ServerPlayer viewer)
	{
		Actor actor = actors.get(player);
		if (actor == null || actor.moves.isEmpty()) { return; }

		Packet packet = new Packet();
		actor.moves.forEach((entry, data) -> packet.add(ActionGroupStatePacket.Type.START, entry, data));
		PacketDistributor.sendToPlayer(viewer, packet.createFor(player.getUUID()));
	}

	static void onServerStop()
	{
		actors.clear();
	}

	private static @Nullable ActionEntry<?> getEntry(String id)
	{
		ResourceLocation location = ResourceLocation.tryParse(id);
		return location != null ? ParCool.getActionRegistry().get(location) : null;
	}

	private static class Actor
	{
		private final Parkourability decoder;
		private final Map<ActionEntry<?>, byte[]> moves = new LinkedHashMap<>(); // only the ones it's doing right now

		private Actor(Player player)
		{
			decoder = new Parkourability(player, ParCool.getActionRegistry());
		}
	}

	private static class Packet
	{
		private final Map<String, List<ActionGroupStatePacket.Entry>> groups = new LinkedHashMap<>();

		private void add(ActionGroupStatePacket.Type type, ActionEntry<?> entry, byte[] data)
		{
			groups.computeIfAbsent(entry.id().getNamespace(), (g) -> new ArrayList<>()).add(new ActionGroupStatePacket.Entry(type, entry, data));
		}

		private boolean isEmpty()
		{
			return groups.isEmpty();
		}

		private ActionStateSetPacket create()
		{
			ActionStateSetPacket packet = new ActionStateSetPacket();
			groups.forEach((group, entries) -> packet.add(new ActionGroupStatePacket(group, entries)));
			return packet;
		}

		private PlayerActionPacket.StoC createFor(UUID uuid)
		{
			PlayerActionPacket.StoC packet = new PlayerActionPacket.StoC();
			packet.set(uuid, new PlayerActionPacket(create()), false);
			return packet;
		}
	}
}
