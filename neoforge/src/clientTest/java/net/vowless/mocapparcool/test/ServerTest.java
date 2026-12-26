package net.vowless.mocapparcool.test;

import com.alrex.parcool.api.action.ActionEntry;
import com.alrex.parcool.common.action.ParCoolActions;
import com.alrex.parcool.common.network.ActionGroupStatePacket;
import com.alrex.parcool.common.network.ActionStateSetPacket;
import com.alrex.parcool.common.network.MultiPlayerActionPacket;
import com.alrex.parcool.common.network.PlayerActionPacket;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Checks on a dedicated server ("gradlew runGameTestServer -PclientTest"), without client classes, what is sent to someone who sees the actor. */
@GameTestHolder("mocap_parcool")
@PrefixGameTestTemplate(false)
public class ServerTest
{
	@GameTest(template = "igloo/top", templateNamespace = "minecraft", timeoutTicks = 400)
	public static void moves(GameTestHelper helper)
	{
		MinecraftServer server = helper.getLevel().getServer();
		List<String> seen = new ArrayList<>();
		ServerPlayer player = join(helper, "Recorded", null), viewer = join(helper, "Viewer", seen);
		helper.onEachTick(() -> { player.doTick(); viewer.doTick(); });

		helper.runAtTickTime(5, () -> command(server, "mocap settings recording start_instantly true"));
		helper.runAtTickTime(10, () -> command(server, "mocap recording start Recorded"));
		helper.runAtTickTime(20, () -> send(player, ActionGroupStatePacket.Type.START, ParCoolActions.HANG_ON, new byte[] {0, 2, 1, 1}));
		helper.runAtTickTime(40, () -> send(player, ActionGroupStatePacket.Type.FINISH, ParCoolActions.HANG_ON, new byte[0]));
		helper.runAtTickTime(50, () -> send(player, ActionGroupStatePacket.Type.START, ParCoolActions.WALL_JUMP, new byte[] {2, 1}));
		helper.runAtTickTime(60, () -> send(player, ActionGroupStatePacket.Type.START, ParCoolActions.CASTAWAY, new byte[0]));
		helper.runAtTickTime(75, () -> send(player, ActionGroupStatePacket.Type.FINISH, ParCoolActions.CASTAWAY, new byte[0]));
		helper.runAtTickTime(90, () -> command(server, "mocap recording stop"));
		helper.runAtTickTime(94, () -> command(server, "mocap recording save servertest"));
		helper.runAtTickTime(100, () -> { seen.clear(); command(server, "mocap playback start servertest"); });
		helper.runAtTickTime(200, () ->
		{
			System.out.println("ST: dedicated " + server.isDedicatedServer() + ", seen " + seen);
			List<String> expected = List.of("START parcool:hang_on", "FINISH parcool:hang_on", "START parcool:wall_jump", "START parcool:castaway", "FINISH parcool:castaway");
			boolean success = seen.equals(expected);
			System.out.println("ST: " + (success ? "test passed" : "FAILED, expected " + expected));
			if (success) { helper.succeed(); } else { helper.fail("wrong moves"); }
		});
	}

	/** Same as a packet from the client of the player. */
	private static void send(ServerPlayer player, ActionGroupStatePacket.Type type, ActionEntry<?> entry, byte[] data)
	{
		ActionStateSetPacket packet = new ActionStateSetPacket();
		packet.add(new ActionGroupStatePacket(entry.id().getNamespace(), List.of(new ActionGroupStatePacket.Entry(type, entry, data))));
		try { PlayerActionPacket.HANDLER.handleInLogicalServer(new PlayerActionPacket(packet), player, null); }
		catch (Throwable e) { System.out.println("ST: ParCool itself failed on the server at " + type + " " + entry.id() + ": " + e); }
	}

	private static ServerPlayer join(GameTestHelper helper, String name, @Nullable List<String> seen)
	{
		MinecraftServer server = helper.getLevel().getServer();
		CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
		ServerPlayer player = new ServerPlayer(server, helper.getLevel(), cookie.gameProfile(), ClientInformation.createDefault());
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		new EmbeddedChannel(connection);
		server.getPlayerList().placeNewPlayer(connection, player, cookie);
		player.connection = new ServerGamePacketListenerImpl(server, connection, player, cookie)
		{
			@Override public void send(Packet<?> packet) { send(packet, null); }

			@Override public void send(Packet<?> packet, @Nullable PacketSendListener listener)
			{
				if (seen != null && packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof MultiPlayerActionPacket moves) { read(moves, seen); }
			}
		};
		Vec3 pos = helper.absoluteVec(new Vec3(2.0, 2.0, 2.0));
		player.teleportTo(helper.getLevel(), pos.x, pos.y, pos.z, 0.0f, 0.0f);
		return player;
	}

	/** Read from bytes, like by a client. */
	private static void read(MultiPlayerActionPacket packet, List<String> seen)
	{
		ByteBuf buf = Unpooled.buffer();
		MultiPlayerActionPacket.HANDLER.encode(buf, packet);
		int players = buf.readInt();
		for (int i = 0; i < players; i++)
		{
			buf.skipBytes(17);
			int groups = buf.readInt();
			for (int j = 0; j < groups; j++)
			{
				for (ActionGroupStatePacket.Entry entry : ActionGroupStatePacket.HANDLER.decode(buf).entries())
				{
					if (entry.type() != ActionGroupStatePacket.Type.DATA) { seen.add(entry.type() + " " + entry.entry().id()); }
				}
			}
		}
	}

	private static void command(MinecraftServer server, String command)
	{
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
	}
}
