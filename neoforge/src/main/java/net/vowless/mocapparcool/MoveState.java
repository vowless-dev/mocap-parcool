package net.vowless.mocapparcool;

import com.alrex.parcool.api.action.Action;
import com.alrex.parcool.api.action.ContinuableAction;
import com.alrex.parcool.common.Parkourability;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.mt1006.mocap.api.v1.extension.MocapRecordingData;
import net.mt1006.mocap.api.v1.extension.actions.MocapActionContext;
import net.mt1006.mocap.api.v1.extension.actions.MocapStateAction;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Moves a player is doing right now, including the ones that started or ended in this tick. */
public class MoveState implements MocapStateAction
{
	private static final int DOING = 1, STARTED = 2;
	private final List<Move> moves = new ArrayList<>();

	private MoveState() {}

	public MoveState(Reader reader)
	{
		int count = reader.readPackedInt();
		for (int i = 0; i < count; i++)
		{
			String id = reader.readString();
			int flags = reader.readByte();
			byte[] data = new byte[reader.readPackedInt()];
			for (int j = 0; j < data.length; j++) { data[j] = reader.readByte(); }
			moves.add(new Move(id, (flags & DOING) != 0, (flags & STARTED) != 0, data));
		}
	}

	/** Players send their moves between ticks and ParCool counts ticks before this is called, so after the first tick it's always 1. */
	public static @Nullable MoveState fromEntity(Entity entity)
	{
		if (!(entity instanceof Player player)) { return null; }
		MoveState state = new MoveState();
		Parkourability parkourability = Parkourability.get(player);
		if (parkourability == null) { return state; }

		for (Action action : parkourability.getActions())
		{
			boolean started = action.getTickSinceStarted() == 1;
			boolean doing = false, ended = false;
			if (action instanceof ContinuableAction continuableAction)
			{
				doing = continuableAction.isDoing();
				ended = !doing && continuableAction.getNotDoingTick() == 1;
			}
			if (doing || started || ended) { state.moves.add(new Move(action.getEntry().id().toString(), doing, started, MoveData.read(action))); }
		}
		return state;
	}

	@Override public boolean differs(MocapStateAction previousAction)
	{
		MoveState previous = (MoveState)previousAction;
		if (moves.stream().anyMatch(Move::started)) { return true; }

		// saved again without it, otherwise a recording trimmed after a jump would begin with it
		if (previous.moves.stream().anyMatch((m) -> m.started && !m.doing)) { return true; }

		List<Move> current = moves.stream().filter(Move::doing).toList();
		List<Move> old = previous.moves.stream().filter(Move::doing).toList();
		if (current.size() != old.size()) { return true; }
		for (int i = 0; i < current.size(); i++)
		{
			if (!current.get(i).id.equals(old.get(i).id) || !Arrays.equals(current.get(i).data, old.get(i).data)) { return true; }
		}
		return false;
	}

	@Override public void write(Writer writer, MocapRecordingData recordingData)
	{
		writer.addPackedInt(moves.size());
		for (Move move : moves)
		{
			writer.addString(move.id);
			writer.addByte((byte)((move.doing ? DOING : 0) | (move.started ? STARTED : 0)));
			writer.addPackedInt(move.data.length);
			for (byte b : move.data) { writer.addByte(b); }
		}
	}

	@Override public Result execute(MocapActionContext ctx)
	{
		if (!(ctx.getEntity() instanceof Player actor)) { return Result.IGNORED; }
		MovePlayback.play(actor, moves, ctx.getTransformer());
		return Result.OK;
	}

	public record Move(String id, boolean doing, boolean started, byte[] data) {}
}
