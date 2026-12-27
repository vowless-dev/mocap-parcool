package net.vowless.mocapparcool;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.mt1006.mocap.api.v1.extension.MocapPositionTransformer;
import org.jetbrains.annotations.Nullable;

import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;

/** Moves recorded values to where the playback is. They are in the format ParCool uses to send them, names of moves are names of their classes. */
public class MoveData
{
	private static final int HIDING_AREA = 2, HIDING_POINT = HIDING_AREA + 6 * Integer.BYTES;

	/** Values sent when a move starts. */
	static byte[] transformStart(String move, byte[] data, MocapPositionTransformer transformer)
	{
		return transform(data, (buffer) ->
		{
			switch (move)
			{
				case "CatLeap", "ClingToCliff", "Slide", "QuickTurn" -> transformHorizontal(buffer, transformer);
				case "HorizontalWallRun" ->
				{
					swap(buffer, 0, 1, transformer); // side of the wall
					transformHorizontal(buffer, transformer);
					transformHorizontal(buffer, transformer);
				}
				case "Dodge", "Roll" ->
				{
					buffer.position(Integer.BYTES - 1); // left and right, numbers are big-endian
					swap(buffer, 2, 3, transformer);
				}
				case "Vault" ->
				{
					swap(buffer, 0, 1, transformer);
					transformDirection(buffer, transformer);
				}
				case "VerticalWallRun" ->
				{
					buffer.position(Double.BYTES + Float.BYTES);
					transformDirection(buffer, transformer);
				}
				case "WallJump" ->
				{
					transformDirection(buffer, transformer);
					transformHorizontal(buffer, transformer);
					swap(buffer, 1, 2, transformer);
				}
				case "RideZipline" ->
				{
					Vec3 offset = readVec(buffer);
					writeVec(buffer, transformer.transformPos(offset).subtract(transformer.transformPos(Vec3.ZERO)));
				}
				case "HideInBlock" ->
				{
					buffer.position(HIDING_AREA);
					transformArea(buffer, transformer);
					transformPos(buffer, transformer);
					transformPos(buffer, transformer);
					transformDirection(buffer, transformer);
				}
				default -> {}
			}
		});
	}

	/** Values that change during a move. */
	static byte[] transformState(String move, byte[] data, MocapPositionTransformer transformer)
	{
		if (!move.equals("HorizontalWallRun")) { return data; }
		return transform(data, (buffer) ->
		{
			float yaw = buffer.getFloat(0);
			buffer.putFloat(transformer.transformRotation(yaw));
		});
	}

	/** Where someone who hides in a block is standing. */
	static @Nullable Vec3 getHidingPoint(byte[] start)
	{
		if (start.length < HIDING_POINT + 3 * Double.BYTES) { return null; }
		return readVec(ByteBuffer.wrap(start).position(HIDING_POINT));
	}

	private interface Transformation
	{
		void apply(ByteBuffer buffer);
	}

	private static byte[] transform(byte[] data, Transformation transformation)
	{
		if (data.length == 0) { return data; }
		byte[] newData = data.clone();
		try { transformation.apply(ByteBuffer.wrap(newData)); }
		catch (BufferUnderflowException | BufferOverflowException | IndexOutOfBoundsException | IllegalArgumentException e) { return data; } // not sent by ParCool
		return newData;
	}

	/** Reads without moving forward, so the new value can be written to the same place. */
	private static Vec3 readVec(ByteBuffer buffer)
	{
		int pos = buffer.position();
		return new Vec3(buffer.getDouble(pos), buffer.getDouble(pos + Double.BYTES), buffer.getDouble(pos + 2 * Double.BYTES));
	}

	private static void writeVec(ByteBuffer buffer, Vec3 vec)
	{
		buffer.putDouble(vec.x).putDouble(vec.y).putDouble(vec.z);
	}

	private static void transformPos(ByteBuffer buffer, MocapPositionTransformer transformer)
	{
		writeVec(buffer, transformer.transformPos(readVec(buffer)));
	}

	private static void transformDirection(ByteBuffer buffer, MocapPositionTransformer transformer)
	{
		writeVec(buffer, transformDirection(readVec(buffer), transformer));
	}

	/** Direction without height. */
	private static void transformHorizontal(ByteBuffer buffer, MocapPositionTransformer transformer)
	{
		int pos = buffer.position();
		Vec3 vec = transformDirection(new Vec3(buffer.getDouble(pos), 0.0, buffer.getDouble(pos + Double.BYTES)), transformer);
		buffer.putDouble(vec.x).putDouble(vec.z);
	}

	/** ParCool expects the lowest and the highest block. */
	private static void transformArea(ByteBuffer buffer, MocapPositionTransformer transformer)
	{
		int pos = buffer.position();
		BlockPos first = transformBlock(buffer, transformer), second = transformBlock(buffer, transformer);
		buffer.position(pos);
		buffer.putInt(Math.min(first.getX(), second.getX())).putInt(Math.min(first.getY(), second.getY())).putInt(Math.min(first.getZ(), second.getZ()));
		buffer.putInt(Math.max(first.getX(), second.getX())).putInt(Math.max(first.getY(), second.getY())).putInt(Math.max(first.getZ(), second.getZ()));
	}

	private static BlockPos transformBlock(ByteBuffer buffer, MocapPositionTransformer transformer)
	{
		BlockPos pos = new BlockPos(buffer.getInt(), buffer.getInt(), buffer.getInt());
		return BlockPos.containing(transformer.transformPos(Vec3.atCenterOf(pos)));
	}

	/** Replaces a value with the other one if the playback is mirrored, for example left with right. */
	private static void swap(ByteBuffer buffer, int first, int second, MocapPositionTransformer transformer)
	{
		int value = buffer.get(buffer.position());
		if (isMirrored(transformer)) { value = (value == first) ? second : (value == second ? first : value); }
		buffer.put((byte)value);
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
}
