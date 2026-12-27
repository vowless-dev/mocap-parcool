package net.vowless.mocapparcool;

import com.alrex.parcool.common.action.Action;
import com.alrex.parcool.common.action.impl.ChargeJump;
import com.alrex.parcool.common.attachment.common.Parkourability;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.mt1006.mocap.api.v1.extension.MocapRecordingData;
import net.mt1006.mocap.api.v1.extension.actions.MocapActionContext;
import net.mt1006.mocap.api.v1.extension.actions.MocapStateAction;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Moves a player is doing right now, including the ones that started in this tick and already ended. */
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
			String name = reader.readString();
			int flags = reader.readByte();
			moves.add(new Move(name, (flags & DOING) != 0, (flags & STARTED) != 0, readData(reader), readData(reader)));
		}
	}

	/** Players send their moves between ticks and ParCool counts ticks before this is called, so after the first tick it's always 1. */
	public static @Nullable MoveState fromEntity(Entity entity)
	{
		if (!(entity instanceof Player player)) { return null; }
		MoveState state = new MoveState();
		for (Action action : Parkourability.get(player).getList())
		{
			boolean started = action.getTickFromLastStarted() == 1;
			boolean charging = action instanceof ChargeJump chargeJump && chargeJump.isCharging(); // visible before the jump
			if (!action.isDoing() && !started && !charging) { continue; }
			state.moves.add(new Move(action.getClass().getSimpleName(), action.isDoing(), started, ReceivedData.getStart(player, action), ReceivedData.getState(player, action)));
		}
		return state;
	}

	@Override public boolean differs(MocapStateAction previousAction)
	{
		MoveState previous = (MoveState)previousAction;
		if (moves.stream().anyMatch(Move::started)) { return true; }

		// saved again without it, otherwise a recording trimmed after a jump would begin with it
		if (previous.moves.stream().anyMatch((m) -> m.started && !m.doing)) { return true; }

		if (moves.size() != previous.moves.size()) { return true; }
		for (int i = 0; i < moves.size(); i++)
		{
			Move move = moves.get(i), old = previous.moves.get(i);
			if (!move.name.equals(old.name) || move.doing != old.doing || !Arrays.equals(move.start, old.start) || !Arrays.equals(move.state, old.state)) { return true; }
		}
		return false;
	}

	@Override public void write(Writer writer, MocapRecordingData recordingData)
	{
		writer.addPackedInt(moves.size());
		for (Move move : moves)
		{
			writer.addString(move.name);
			writer.addByte((byte)((move.doing ? DOING : 0) | (move.started ? STARTED : 0)));
			writeData(writer, move.start);
			writeData(writer, move.state);
		}
	}

	private static byte[] readData(Reader reader)
	{
		byte[] data = new byte[reader.readPackedInt()];
		for (int i = 0; i < data.length; i++) { data[i] = reader.readByte(); }
		return data;
	}

	private static void writeData(Writer writer, byte[] data)
	{
		writer.addPackedInt(data.length);
		for (byte b : data) { writer.addByte(b); }
	}

	@Override public Result execute(MocapActionContext ctx)
	{
		if (!(ctx.getEntity() instanceof Player actor)) { return Result.IGNORED; }
		MovePlayback.play(actor, moves, ctx.getTransformer());
		return Result.OK;
	}

	/**
	 * @param doing false if it already ended, or if the player is only charging a jump
	 * @param start values sent when it started
	 * @param state values that can change every tick
	 */
	public record Move(String name, boolean doing, boolean started, byte[] start, byte[] state) {}
}
