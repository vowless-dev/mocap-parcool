package net.vowless.mocapparcool;

import com.alrex.parcool.api.action.Action;
import com.alrex.parcool.api.action.ActionEntry;
import com.alrex.parcool.api.action.SynchronizedProperty;
import com.alrex.parcool.common.Parkourability;
import com.alrex.parcool.common.action.InteractingWallDirection;
import com.alrex.parcool.common.action.ParCoolActions;
import com.alrex.parcool.common.network.ActionGroupStatePacket;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.mt1006.mocap.api.v1.extension.MocapPositionTransformer;
import net.vowless.mocapparcool.mixin.SynchronizedDataHolderAccessor;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Comparator;

/** Values that belong to a move, like the side of the wall. They are kept in the format ParCool uses to send them. */
public class MoveData
{
	private static final byte[] EMPTY = new byte[0];

	/** ParCool only packs values that changed, so all of them have to be marked. */
	public static byte[] read(Action action)
	{
		SynchronizedProperty<?>[] properties = getProperties(action);
		if (properties.length == 0) { return EMPTY; }

		boolean[] dirty = new boolean[properties.length];
		for (int i = 0; i < properties.length; i++)
		{
			dirty[i] = properties[i].isDirty();
			properties[i].setDirty(true);
		}
		ActionGroupStatePacket.Entry entry = action.getSynchronizedData().packToEntry(ActionGroupStatePacket.Type.DATA, action.getEntry());
		for (int i = 0; i < properties.length; i++) { properties[i].setDirty(dirty[i]); }
		return entry != null ? entry.data() : EMPTY;
	}

	/** Moves recorded values to where the playback is. The decoder can't belong to a real player or actor, as its values get changed. */
	public static byte[] transform(Parkourability decoder, ActionEntry<?> entry, byte[] data, MocapPositionTransformer transformer)
	{
		Action action = decoder.get(entry);
		SynchronizedProperty<?>[] properties = getProperties(action);
		if (data.length == 0 || properties.length == 0) { return data; }

		action.getSynchronizedData().acceptPacket(new ActionGroupStatePacket.Entry(ActionGroupStatePacket.Type.DATA, entry, data));
		for (int i = 0; i < properties.length; i++) { transform(properties[i], entry.id().toString(), i, transformer); }
		return read(action);
	}

	/** Where someone who hides in a block is standing. */
	public static @Nullable Vec3 getHidingPoint(Parkourability parkourability)
	{
		return getProperties(parkourability.get(ParCoolActions.HIDE_IN_BLOCK))[2].get() instanceof Vec3 point ? point : null;
	}

	private static SynchronizedProperty<?>[] getProperties(Action action)
	{
		return ((SynchronizedDataHolderAccessor)action.getSynchronizedData()).mocap_parcool$getProperties();
	}

	@SuppressWarnings("unchecked")
	private static <T> void transform(SynchronizedProperty<T> property, String move, int index, MocapPositionTransformer transformer)
	{
		T value = property.get();
		if (value == null) { return; }

		Object newValue = value;
		if (value instanceof InteractingWallDirection direction) { newValue = transformWall(direction, transformer); }
		else if (value instanceof Enum<?> constant) { newValue = transformEnum(constant, transformer); }
		else if (value instanceof Vec3 vec) { newValue = isPosition(move, index) ? transformer.transformPos(vec) : transformDirection(vec, transformer); }
		else if (value instanceof BlockPos pos) { newValue = BlockPos.containing(transformer.transformPos(Vec3.atCenterOf(pos))); }
		else if (value instanceof Float number)
		{
			if (isRotation(move, index)) { newValue = transformer.transformRotation(number); }
			else if (move.equals("parcool:grapple") && index == 3) { newValue = number * getScale(transformer); } // length of the rope
		}
		else if (value instanceof Boolean leftToWall && move.equals("parcool:horizontal_wall_run") && index == 1) { newValue = leftToWall != isMirrored(transformer); }
		else if (value instanceof Byte left && move.equals("parcool:skydive") && index == 1) { newValue = isMirrored(transformer) ? (byte)-left : left; }
		property.set((T)newValue);
	}

	private static boolean isPosition(String move, int index)
	{
		return (move.equals("parcool:grapple") || move.equals("parcool:hide_in_block")) && (index == 1 || index == 2);
	}

	private static boolean isRotation(String move, int index)
	{
		return (move.equals("parcool:dodge") && index == 1) || (move.equals("parcool:long_jump") && index == 0);
	}

	private static InteractingWallDirection transformWall(InteractingWallDirection direction, MocapPositionTransformer transformer)
	{
		Vec3 vec = transformDirection(direction.asVec(), transformer);
		return Arrays.stream(InteractingWallDirection.values())
				.filter((d) -> d.isOblique() == direction.isOblique() && d.isProtrusion() == direction.isProtrusion())
				.max(Comparator.comparingDouble((d) -> d.asVec().dot(vec))).orElse(direction);
	}

	/** Enums of moves aren't public, so they are told apart by names. */
	private static Enum<?> transformEnum(Enum<?> constant, MocapPositionTransformer transformer)
	{
		String name = switch (constant.name())
		{
			case "LEFT" -> isMirrored(transformer) ? "RIGHT" : "LEFT";
			case "RIGHT" -> isMirrored(transformer) ? "LEFT" : "RIGHT";
			case "X" -> isAxisSwapped(transformer) ? "Z" : "X";
			case "Z" -> isAxisSwapped(transformer) ? "X" : "Z";
			default -> constant.name();
		};
		for (Enum<?> other : constant.getDeclaringClass().getEnumConstants())
		{
			if (other.name().equals(name)) { return other; }
		}
		return constant;
	}

	private static Vec3 transformDirection(Vec3 vec, MocapPositionTransformer transformer)
	{
		return transformer.transformPos(vec).subtract(transformer.transformPos(Vec3.ZERO)).normalize().scale(vec.length());
	}

	private static boolean isMirrored(MocapPositionTransformer transformer)
	{
		Vec3 x = transformDirection(new Vec3(1.0, 0.0, 0.0), transformer);
		Vec3 z = transformDirection(new Vec3(0.0, 0.0, 1.0), transformer);
		return x.x * z.z - x.z * z.x < 0.0;
	}

	private static boolean isAxisSwapped(MocapPositionTransformer transformer)
	{
		Vec3 x = transformDirection(new Vec3(1.0, 0.0, 0.0), transformer);
		return Math.abs(x.z) > Math.abs(x.x);
	}

	private static float getScale(MocapPositionTransformer transformer)
	{
		return (float)transformer.transformPos(new Vec3(1.0, 0.0, 0.0)).distanceTo(transformer.transformPos(Vec3.ZERO));
	}
}
