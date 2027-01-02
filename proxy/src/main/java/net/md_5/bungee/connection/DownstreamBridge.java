package net.md_5.bungee.connection;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import lombok.RequiredArgsConstructor;
import net.md_5.bungee.EntityMap;
import net.md_5.bungee.ServerConnection;
import net.md_5.bungee.UserConnection;
import net.md_5.bungee.Util;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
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

import java.util.Collection;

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
        if (server.isObsolete()) {
            throw new CancelSendSignal();
        }

        PluginMessageEvent event = new PluginMessageEvent(server, con, pluginMessage.getTag(), pluginMessage.getData().clone());
        if (bungee.getPluginManager().callEvent(event).isCancelled()) {
            throw new CancelSendSignal();
        }

        if (pluginMessage.getTag().equals(PacketFAPluginMessage.BUNGEE_CHANNEL)) {
            handleBungeeMessage(pluginMessage.getData());
            // clients will die if you don't cancel the message, it has no need to go out anyway
            throw new CancelSendSignal();
        }

        if (!con.getPendingConnection().supportsPluginMessages()) {
            throw new CancelSendSignal();
        }

        server.trackChannels(pluginMessage);
        InitialHandler.keepProxyChannels(pluginMessage, con);
    }

    private void handleBungeeMessage(byte[] data) {
        ByteArrayDataInput in = ByteStreams.newDataInput(data);
        ByteArrayDataOutput out = ByteStreams.newDataOutput();
        String subChannel = in.readUTF();

        switch (subChannel) {
            case "ForwardToPlayer" -> {
                ProxiedPlayer target = bungee.getPlayer(in.readUTF());
                if (target != null && target.getServer() instanceof ServerConnection targetServer && targetServer.getInfo().supportsPluginMessages()) {
                    // Read data from server
                    String channel = in.readUTF();
                    byte[] payload = new byte[in.readShort()];
                    in.readFully(payload);

                    // Prepare new data to send
                    ByteArrayDataOutput forwarded = ByteStreams.newDataOutput();
                    forwarded.writeUTF(channel);
                    forwarded.writeShort(payload.length);
                    forwarded.write(payload);
                    targetServer.sendData(PacketFAPluginMessage.BUNGEE_CHANNEL, forwarded.toByteArray());
                }
            }
            case "Connect" -> {
                ServerInfo target = bungee.getServerInfo(in.readUTF());
                if (target != null) {
                    con.connect(target, ServerConnectEvent.Reason.PLUGIN_MESSAGE);
                }
            }
            case "ConnectOther" -> {
                ProxiedPlayer player = bungee.getPlayer(in.readUTF());
                ServerInfo target = bungee.getServerInfo(in.readUTF());
                if (player != null && target != null) {
                    player.connect(target, ServerConnectEvent.Reason.PLUGIN_MESSAGE);
                }
            }
            case "GetPlayerServer" -> {
                String name = in.readUTF();
                ProxiedPlayer player = bungee.getPlayer(name);
                out.writeUTF("GetPlayerServer");
                out.writeUTF(name);
                out.writeUTF((player != null && player.getServer() != null) ? player.getServer().getInfo().getName() : "");
            }
            case "IP" -> {
                out.writeUTF("IP");
                out.writeUTF(con.getAddress().getHostString());
                out.writeInt(con.getAddress().getPort());
            }
            case "IPOther" -> {
                ProxiedPlayer player = bungee.getPlayer(in.readUTF());
                if (player != null) {
                    out.writeUTF("IPOther");
                    out.writeUTF(player.getName());
                    out.writeUTF(player.getAddress().getHostString());
                    out.writeInt(player.getAddress().getPort());
                }
            }
            case "PlayerCount" -> {
                String target = in.readUTF();
                if (target.equals("ALL")) {
                    out.writeUTF("PlayerCount");
                    out.writeUTF("ALL");
                    out.writeInt(bungee.getOnlineCount());
                } else {
                    ServerInfo info = bungee.getServerInfo(target);
                    if (info != null) {
                        out.writeUTF("PlayerCount");
                        out.writeUTF(info.getName());
                        out.writeInt(info.getPlayers().size());
                    }
                }
            }
            case "PlayerList" -> {
                String target = in.readUTF();
                if (target.equals("ALL")) {
                    out.writeUTF("PlayerList");
                    out.writeUTF("ALL");
                    out.writeUTF(playerNames(bungee.getPlayers()));
                } else {
                    ServerInfo info = bungee.getServerInfo(target);
                    if (info != null) {
                        out.writeUTF("PlayerList");
                        out.writeUTF(info.getName());
                        out.writeUTF(playerNames(info.getPlayers()));
                    }
                }
            }
            case "GetServers" -> {
                out.writeUTF("GetServers");
                out.writeUTF(Util.csv(bungee.getServers().keySet()));
            }
            case "Message" -> {
                String target = in.readUTF();
                String message = in.readUTF();
                if (target.equals("ALL")) {
                    for (ProxiedPlayer player : bungee.getPlayers()) {
                        player.sendMessage(message);
                    }
                } else {
                    ProxiedPlayer player = bungee.getPlayer(target);
                    if (player != null) {
                        player.sendMessage(message);
                    }
                }
            }
            case "GetServer" -> {
                out.writeUTF("GetServer");
                out.writeUTF(server.getInfo().getName());
            }
            case "UUID" -> {
                out.writeUTF("UUID");
                out.writeUTF(undashedUuid(con));
            }
            case "UUIDOther" -> {
                ProxiedPlayer player = bungee.getPlayer(in.readUTF());
                if (player != null) {
                    out.writeUTF("UUIDOther");
                    out.writeUTF(player.getName());
                    out.writeUTF(undashedUuid(player));
                }
            }
            case "ServerIP" -> {
                ServerInfo info = bungee.getServerInfo(in.readUTF());
                if (info != null && !info.getAddress().isUnresolved()) {
                    out.writeUTF("ServerIP");
                    out.writeUTF(info.getName());
                    out.writeUTF(info.getAddress().getAddress().getHostAddress());
                    out.writeShort(info.getAddress().getPort());
                }
            }
            case "KickPlayer" -> {
                ProxiedPlayer player = bungee.getPlayer(in.readUTF());
                if (player != null) {
                    player.disconnect(in.readUTF());
                }
            }
        }

        // Reply back along the BungeeCord channel if there is something to send
        byte[] reply = out.toByteArray();
        if (reply.length != 0) {
            server.sendData(PacketFAPluginMessage.BUNGEE_CHANNEL, reply);
        }
    }

    private static String playerNames(Collection<ProxiedPlayer> players) {
        return Util.csv(players.stream().map(ProxiedPlayer::getName).toList());
    }

    private static String undashedUuid(ProxiedPlayer player) {
        return player.getUniqueId().toString().replace("-", "");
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
