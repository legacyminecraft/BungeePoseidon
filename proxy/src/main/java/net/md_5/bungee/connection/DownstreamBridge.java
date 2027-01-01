package net.md_5.bungee.connection;

import com.google.common.io.ByteStreams;
import lombok.RequiredArgsConstructor;
import net.md_5.bungee.EntityMap;
import net.md_5.bungee.ServerConnection;
import net.md_5.bungee.UserConnection;
import net.md_5.bungee.Util;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.event.ServerDisconnectEvent;
import net.md_5.bungee.api.event.ServerKickEvent;
import net.md_5.bungee.netty.ChannelWrapper;
import net.md_5.bungee.netty.PacketHandler;
import net.md_5.bungee.netty.PacketWrapper;
import net.md_5.bungee.protocol.packet.Packet6ATransaction;
import net.md_5.bungee.protocol.packet.PacketFAPluginMessage;
import net.md_5.bungee.protocol.packet.PacketFFKick;

import java.io.DataInput;

@RequiredArgsConstructor
public class DownstreamBridge extends PacketHandler {

    private final ProxyServer bungee;
    private final UserConnection con;
    private final ServerConnection server;

    @Override
    public void exception(Throwable t) throws Exception {
        if (server.isObsolete()) {
            // do not perform any actions if the user has already moved
            return;
        }

        if (!connectToNextServer()) {
            con.disconnect(Util.exception(t));
        }
    }

    private boolean connectToNextServer() {
        ServerInfo def = con.updateAndGetNextServer(server.getInfo());
        if (def == null) {
            return false;
        }

        server.setObsolete(true);
        con.connect(def, null, true, ServerConnectEvent.Reason.SERVER_DOWN_REDIRECT);
        con.sendMessage(bungee.getTranslation("server_went_down"));
        return true;
    }

    @Override
    public void disconnected(ChannelWrapper channel) throws Exception {
        // We lost connection to the server
        server.getInfo().removePlayer(con);
        if (bungee.getReconnectHandler() != null) {
            bungee.getReconnectHandler().setServer(con);
        }
        bungee.getPluginManager().callEvent(new ServerDisconnectEvent(con, server.getInfo()));

        // do not perform any actions if the user has already moved or quit
        if (!server.isObsolete() && con.isConnected() && !connectToNextServer()) {
            con.disconnect(bungee.getTranslation("lost_connection"));
        }
    }

    @Override
    public void handle(PacketWrapper packet) throws Exception {
        if (!server.isObsolete()) {
            EntityMap.rewrite(packet.buf, con.getServerEntityId(), con.getClientEntityId());
            con.sendPacket(packet);
        }
    }

    @Override
    public void handle(Packet6ATransaction transaction) throws Exception {
        if (!server.isObsolete()) {
            con.getPingCalculator().onSendPacket(transaction);
        }
    }

    @Override
    public void handle(PacketFAPluginMessage pluginMessage) throws Exception {
        DataInput in = ByteStreams.newDataInput(pluginMessage.getData());
        PluginMessageEvent event = new PluginMessageEvent(con.getServer(), con, pluginMessage.getTag(), pluginMessage.getData().clone());

        if (bungee.getPluginManager().callEvent(event).isCancelled()) {
            throw new CancelSendSignal();
        }

        if (pluginMessage.getTag().equals(PacketFAPluginMessage.BUNGEE_CHANNEL)) {
            String subChannel = in.readUTF();

            // TODO: we should expand it further to match modern handling
            // see: https://github.com/SpigotMC/BungeeCord/blob/55e1b0bbe776e4b3af6c572a2b3d43fb60a526b1/proxy/src/main/java/net/md_5/bungee/connection/DownstreamBridge.java#L323
            switch (subChannel) {
                case "Connect" -> {
                    ServerInfo server = bungee.getServerInfo(in.readUTF());
                    if (server != null) {
                        con.connect(server, ServerConnectEvent.Reason.PLUGIN_MESSAGE);
                    }
                }
                default ->
                    bungee.getLogger().warning("Received unknown/unimplemented Bungee subchannel \"" + subChannel + "\"!");
            }

            // clients will die if you don't cancel the message, it has no need to go out anyway
            throw new CancelSendSignal();
        }
    }

    @Override
    public void handle(PacketFFKick kick) throws Exception {
        ServerInfo def = con.updateAndGetNextServer(server.getInfo());
        ServerKickEvent event = bungee.getPluginManager().callEvent(new ServerKickEvent(con, server.getInfo(), kick.getMessage(), def, ServerKickEvent.State.CONNECTED));
        server.setObsolete(true);
        if (event.isCancelled() && event.getCancelServer() != null) {
            con.connectNow(event.getCancelServer(), ServerConnectEvent.Reason.KICK_REDIRECT);
        } else {
            con.disconnect(event.getKickReason());
        }
        throw new CancelSendSignal();
    }

    @Override
    public String toString() {
        return "[" + con.getName() + "] <-> DownstreamBridge <-> [" + server.getInfo().getName() + "]";
    }
}
