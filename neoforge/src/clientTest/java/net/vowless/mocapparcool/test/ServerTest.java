package net.vowless.mocapparcool.test;

import com.alrex.parcool.common.action.impl.ClingToCliff;
import com.alrex.parcool.common.action.impl.Dodge;
import com.alrex.parcool.common.action.impl.FastRun;
import com.alrex.parcool.common.action.impl.WallJump;
import com.alrex.parcool.common.network.payload.ActionStatePayload;
import com.alrex.parcool.common.network.payload.ActionStatePayload.Entry;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Checks on a dedicated server ("gradlew runServer -PclientTest"), without client classes, what is sent to someone who sees the actor. */
@EventBusSubscriber(modid = "mocap_parcool", value = Dist.DEDICATED_SERVER)
public class ServerTest
{
	private static final List<String> seen = new ArrayList<>(), seenByLateViewer = new ArrayList<>();
	private static final byte[] CLING = ByteBuffer.allocate(16).putDouble(0.0).putDouble(1.0).array(), ARM = ByteBuffer.allocate(4).putFloat(0.5f).array(),
			DODGE = ByteBuffer.allocate(20).putInt(2).putDouble(1.0).putDouble(0.0).array(),
			WALL_JUMP = ByteBuffer.allocate(41).putDouble(0.0).putDouble(1.0).putDouble(0.0).putDouble(1.0).putDouble(0.0).put((byte)1).array();
	private static ServerPlayer player, viewer, lateViewer;
	private static int ticks = 0;

	@SubscribeEvent public static void onTick(ServerTickEvent.Pre event)
	{
		MinecraftServer server = event.getServer();
		switch (++ticks)
		{
			case 40 -> { player = join(server, "Recorded", null); viewer = join(server, "Viewer", seen); }
			case 60 -> command("mocap settings recording start_instantly true");
			case 65 -> command("mocap recording start");
			case 80 -> send(new Entry(ClingToCliff.class, Entry.Type.Start, CLING));
			case 90 -> send(new Entry(ClingToCliff.class, Entry.Type.Normal, ARM));
			case 100 -> send(new Entry(ClingToCliff.class, Entry.Type.Finish, new byte[0]));
			case 110 -> send(new Entry(WallJump.class, Entry.Type.Start, WALL_JUMP), new Entry(WallJump.class, Entry.Type.Finish, new byte[0]));
			case 120 -> send(new Entry(Dodge.class, Entry.Type.Start, DODGE));
			case 130 -> send(new Entry(Dodge.class, Entry.Type.Finish, new byte[0]));
			case 140 -> send(new Entry(FastRun.class, Entry.Type.Start, new byte[0]));
			case 340 -> send(new Entry(FastRun.class, Entry.Type.Finish, new byte[0]));
			case 350 -> command("mocap recording stop");
			case 354 -> command("mocap recording save servertest");
			case 360 -> { seen.clear(); command("mocap playback start servertest"); }
			case 445 -> lateViewer = join(server, "Late", seenByLateViewer);
			case 700 -> check();
		}

		// packets arrive before players tick
		for (ServerPlayer p : server.getPlayerList().getPlayers())
		{
			p.connection.chunkSender.onChunkBatchReceivedByClient(64.0f); // like a real client
			server.overworld().getChunkSource().move(p);
			p.doTick();
		}
	}

	private static void check()
	{
		System.out.println("ST: seen " + seen + ", by late viewer " + seenByLateViewer);
		List<String> expected = List.of(toString(new Entry(ClingToCliff.class, Entry.Type.Start, CLING)), toString(new Entry(ClingToCliff.class, Entry.Type.Normal, ARM)), "Finish ClingToCliff []",
				toString(new Entry(WallJump.class, Entry.Type.Start, WALL_JUMP)), "Finish WallJump []", toString(new Entry(Dodge.class, Entry.Type.Start, DODGE)), "Finish Dodge []",
				"Start FastRun []", "Finish FastRun []");
		boolean success = seen.equals(expected) && seenByLateViewer.equals(List.of("Start FastRun []", "Finish FastRun []"));
		System.out.println("ST: " + (success ? "test passed" : "FAILED, expected " + expected));
		System.out.flush();
		Runtime.getRuntime().halt(success ? 0 : 1);
	}

	/** Same as a packet from the client of the player. */
	private static void send(Entry... entries)
	{
		new ActionStatePayload(player.getUUID(), List.of(entries)).processPlayer(player);
	}

	private static ServerPlayer join(MinecraftServer server, String name, @Nullable List<String> seen)
	{
		ServerLevel level = server.overworld();
		CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
		ServerPlayer player = new ServerPlayer(server, level, cookie.gameProfile(), ClientInformation.createDefault());
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		new EmbeddedChannel(connection);
		server.getPlayerList().placeNewPlayer(connection, player, cookie);
		player.connection = new ServerGamePacketListenerImpl(server, connection, player, cookie)
		{
			@Override public void send(Packet<?> packet) { send(packet, null); }

			@Override public void send(Packet<?> packet, @Nullable PacketSendListener listener)
			{
				if (seen != null && packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ActionStatePayload moves) { read(moves, seen); }
			}
		};
		player.setPos(level.getSharedSpawnPos().getBottomCenter());
		return player;
	}

	/** Read from bytes, like by a client. */
	private static void read(ActionStatePayload payload, List<String> seen)
	{
		ByteBuf buf = Unpooled.buffer();
		ActionStatePayload.CODEC.encode(buf, payload);
		ActionStatePayload.CODEC.decode(buf).states().forEach((entry) -> seen.add(toString(entry)));
	}

	private static String toString(Entry entry)
	{
		return entry.type() + " " + entry.action().getSimpleName() + " " + java.util.Arrays.toString(entry.data()).replace(" ", "");
	}

	private static void command(String command)
	{
		player.getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack().withPermission(4), command);
	}
}
