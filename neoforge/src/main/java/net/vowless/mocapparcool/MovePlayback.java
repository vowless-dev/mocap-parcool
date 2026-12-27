package net.vowless.mocapparcool;

import com.alrex.parcool.common.action.Action;
import com.alrex.parcool.common.action.Actions;
import com.alrex.parcool.common.action.impl.HideInBlock;
import com.alrex.parcool.common.network.payload.ActionStatePayload;
import com.alrex.parcool.common.network.payload.ActionStatePayload.Entry;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.mt1006.mocap.api.v1.extension.MocapPositionTransformer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sends moves of actors in the same packets ParCool uses for moves of players.
 * Nothing gets started on the server, because there it could hurt the actor or change its attributes.
 */
public class MovePlayback
{
	private static final int HIDING_TRANSITION = 3; // before that it moves like recorded
	private static final byte[] EMPTY = new byte[0];
	private static final Map<Player, Actor> actors = new HashMap<>();

	static void play(Player player, List<MoveState.Move> moves, MocapPositionTransformer transformer)
	{
		if (!actors.containsKey(player)) { actors.keySet().removeIf(Player::isRemoved); }
		Actor actor = actors.computeIfAbsent(player, (p) -> new Actor());

		Map<Class<? extends Action>, MoveState.Move> previousMoves = new LinkedHashMap<>(actor.moves);
		actor.moves.clear();
		for (MoveState.Move recorded : moves)
		{
			Class<? extends Action> action = Actions.getByName(recorded.name());
			if (action == null) { continue; } // from another version of ParCool

			MoveState.Move previous = previousMoves.remove(action);
			boolean wasDoing = previous != null && previous.doing();
			boolean start = recorded.started() || (recorded.doing() && !wasDoing);
			MoveState.Move move = new MoveState.Move(recorded.name(), recorded.doing(), start,
					MoveData.transformStart(recorded.name(), recorded.start(), transformer), MoveData.transformState(recorded.name(), recorded.state(), transformer));

			if (wasDoing && (start || !move.doing())) { actor.add(action, Entry.Type.Finish, EMPTY); }
			if (start) { actor.add(action, Entry.Type.Start, move.start()); }
			if (move.state().length != 0 && (start || previous == null || !Arrays.equals(move.state(), previous.state()))) { actor.add(action, Entry.Type.Normal, move.state()); }
			if (start && !move.doing()) { actor.add(action, Entry.Type.Finish, EMPTY); }
			else { actor.moves.put(action, move); }
		}

		previousMoves.forEach((action, move) ->
		{
			if (move.doing()) { actor.add(action, Entry.Type.Finish, EMPTY); }
			else { actor.add(action, Entry.Type.Normal, new byte[move.state().length]); } // stopped charging a jump
		});
		actor.setHidingPoint(player, actor.moves.containsKey(HideInBlock.class) ? MoveData.getHidingPoint(actor.moves.get(HideInBlock.class).start()) : null);
	}

	/** Has to be called after mocap moved its actors, as it would push them out of the block. */
	static void onEndTick()
	{
		actors.forEach((player, actor) ->
		{
			if (player.isRemoved()) { return; }
			if (!actor.entries.isEmpty())
			{
				// not with moves of players, because clients skip the rest of that packet if they can't see one of them
				PacketDistributor.sendToPlayersTrackingEntity(player, new ActionStatePayload(player.getUUID(), List.copyOf(actor.entries)));
				actor.entries.clear();
			}

			if (actor.hidingPoint == null || ++actor.hidingTicks < HIDING_TRANSITION) { return; }
			player.setDeltaMovement(Vec3.ZERO);
			player.setNoGravity(true);
			player.setPos(actor.hidingPoint);

			// Packets of mocap and Minecraft add up on clients when someone stops moving, so the actor could stand next to the block.
			if (actor.hidingTicks == HIDING_TRANSITION + 3 && player.level() instanceof ServerLevel level)
			{
				level.getChunkSource().broadcast(player, ClientboundEntityPositionSyncPacket.of(player));
			}
		});
	}

	/** Someone who comes closer or joins during a move only gets to know about it this way. */
	static void onStartTracking(Player player, ServerPlayer viewer)
	{
		Actor actor = actors.get(player);
		if (actor == null || actor.moves.isEmpty()) { return; }

		List<Entry> entries = new ArrayList<>();
		actor.moves.forEach((action, move) ->
		{
			if (move.doing()) { entries.add(new Entry(action, Entry.Type.Start, move.start())); }
			if (move.state().length != 0) { entries.add(new Entry(action, Entry.Type.Normal, move.state())); }
		});
		PacketDistributor.sendToPlayer(viewer, new ActionStatePayload(player.getUUID(), entries));
	}

	static void onServerStop()
	{
		actors.clear();
	}

	private static class Actor
	{
		private final Map<Class<? extends Action>, MoveState.Move> moves = new LinkedHashMap<>(); // only the ones it's doing right now
		private final List<Entry> entries = new ArrayList<>(); // sent at the end of the tick, together with the position

		private Vec3 hidingPoint = null;
		private int hidingTicks = 0;

		private void add(Class<? extends Action> action, Entry.Type type, byte[] data)
		{
			entries.add(new Entry(action, type, data));
		}

		private void setHidingPoint(Player player, Vec3 val)
		{
			boolean wasHiding = hidingPoint != null, isHiding = val != null;
			hidingPoint = val;
			if (wasHiding == isHiding) { return; }
			hidingTicks = 0;
			player.noPhysics = isHiding;
			player.setNoGravity(false);
		}
	}
}
