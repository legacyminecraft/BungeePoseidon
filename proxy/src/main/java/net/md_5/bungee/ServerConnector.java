package net.md_5.bungee;

import com.google.common.base.Preconditions;
import com.legacyminecraft.bungeeposeidon.forwarding.PlayerDataForwarding;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.api.event.ServerKickEvent;
import net.md_5.bungee.api.event.ServerSwitchEvent;
import net.md_5.bungee.connection.CancelSendSignal;
import net.md_5.bungee.connection.DownstreamBridge;
import net.md_5.bungee.netty.ChannelWrapper;
import net.md_5.bungee.netty.HandlerBoss;
import net.md_5.bungee.netty.PacketHandler;
import net.md_5.bungee.protocol.packet.Packet1Login;
import net.md_5.bungee.protocol.packet.Packet2Handshake;
import net.md_5.bungee.protocol.packet.Packet9Respawn;
import net.md_5.bungee.protocol.packet.PacketFAPluginMessage;
import net.md_5.bungee.protocol.packet.PacketFFKick;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

@RequiredArgsConstructor
public class ServerConnector extends PacketHandler {

    private final ProxyServer bungee;
    @Getter
    private ChannelWrapper ch;
    @Getter
    private final UserConnection user;
    @Getter
    private final BungeeServerInfo target;
    @Getter
    private State thisState = State.LOGIN;
    private final Set<String> serverChannels = new HashSet<>();
    private final List<PacketFAPluginMessage> heldPluginMessages = new ArrayList<>();

    private enum State {
        LOGIN, FINISHED
    }

    @Override
    public void exception(Throwable t) throws Exception {
        String message = "Exception Connecting:" + Util.exception(t);
        if (!user.hasActiveServer()) {
            user.disconnect(message);
        } else {
            user.resetServerJoinQueue();
            user.sendMessage(ChatColor.RED + message);
        }
    }

    @Override
    public void connected(ChannelWrapper channel) throws Exception {
        this.ch = channel;

        forwardPlayerData();
        channel.write(user.getPendingConnection().getHandshake());
        updateServerChannels();
        channel.write(user.getPendingConnection().getLogin());
    }

    private void forwardPlayerData() {
        String secret = target.getSecret();
        if (secret == null) {
            return;
        }

        byte[] payload = PlayerDataForwarding.createForwardingData(
                secret.getBytes(StandardCharsets.UTF_8),
                user.getAddress().getAddress(),
                user.getProfile(),
                user.isAuthenticated());
        ch.write(new PacketFAPluginMessage(PlayerDataForwarding.CHANNEL, payload));
    }

    @Override
    public void disconnected(ChannelWrapper channel) throws Exception {
        user.getPendingConnects().remove(target);

        // Don't leave the user without a server if the connection was closed before the login finished
        if (user.isConnected() && !user.hasActiveServer() && user.getPendingConnects().isEmpty()) {
            ServerInfo def = user.updateAndGetNextServer(target);
            if (def != null) {
                user.sendMessage(bungee.getTranslation("fallback_lobby"));
                user.connect(def, null, true, ServerConnectEvent.Reason.LOBBY_FALLBACK);
            } else {
                user.disconnect(bungee.getTranslation("lost_connection"));
            }
        }
    }

    @Override
    public void handle(Packet1Login login) throws Exception {
        Preconditions.checkState(thisState == State.LOGIN, "Not exepcting LOGIN");

        ServerConnection server = new ServerConnection(ch, target);
        ServerConnectedEvent event = new ServerConnectedEvent(user, server);
        bungee.getPluginManager().callEvent(event);

        // The channels may have changed while the server was processing the login
        updateServerChannels();

        DownstreamBridge bridge = new DownstreamBridge(bungee, user, server);
        ServerInfo from;
        synchronized (user.getSwitchMutex()) {
            from = (user.getServer() != null) ? user.getServer().getInfo() : null;
            if (user.getServer() == null) {
                // First connection: the client adopts this ID via the forwarded Packet1Login. On a server switch no
                // login is sent, so the client keeps its original ID and EntityMap must rewrite between the two.
                user.setClientEntityId(login.getEntityId());
            }
            user.setServerEntityId(login.getEntityId());

            if (user.getServer() != null) {
                byte oppositeDimension = (byte) (login.getDimension() >= 0 ? -1 : 0);
                user.unsafe().sendPacket(new Packet9Respawn(oppositeDimension));
                user.unsafe().sendPacket(new Packet9Respawn(login.getDimension()));

                // The client would otherwise keep the channels of the old server
                Set<String> oldChannels = new HashSet<>(user.getServer().getRegisteredChannels());
                oldChannels.removeAll(bungee.getChannels());
                if (!oldChannels.isEmpty()) {
                    user.unsafe().sendPacket(PacketFAPluginMessage.unregister(oldChannels));
                }

                // Remove from old servers
                user.getServer().setObsolete(true);
                user.getServer().disconnect("Quitting");
            } else {
                user.unsafe().sendPacket(login);
                if (user.getPendingConnection().supportsPluginMessages()) {
                    registerChannels(user.unsafe()::sendPacket, bungee.getChannels());
                }
            }

            // TODO: Fix this?
            if (!user.isConnected()) {
                server.disconnect("Quitting");
                // Silly server admins see stack trace and die
                bungee.getLogger().warning("No client connected for pending server!");
                return;
            }

            // Add to new server
            // TODO: Move this to the connected() method of DownstreamBridge
            target.addPlayer(user);
            user.getPendingConnects().remove(target);
            user.resetServerJoinQueue();

            user.setServer(server);
            ch.getHandle().pipeline().get(HandlerBoss.class).setHandler(bridge);
        }

        bungee.getPluginManager().callEvent(new ServerSwitchEvent(user, from));

        thisState = State.FINISHED;

        for (PacketFAPluginMessage pluginMessage : heldPluginMessages) {
            try {
                bridge.handle(pluginMessage);
                user.unsafe().sendPacket(pluginMessage);
            } catch (CancelSendSignal ignored) {
            }
        }

        throw new CancelSendSignal();
    }

    @Override
    public void handle(PacketFAPluginMessage pluginMessage) throws Exception {
        // The user may still be on another server, so hold messages back until the login has finished
        heldPluginMessages.add(pluginMessage);
        throw new CancelSendSignal();
    }

    private void updateServerChannels() {
        if (!target.supportsPluginMessages()) {
            return;
        }

        Set<String> channels = new HashSet<>(bungee.getChannels());
        channels.addAll(user.getPendingConnection().getRegisteredChannels());

        Set<String> removed = new HashSet<>(serverChannels);
        removed.removeAll(channels);
        if (!removed.isEmpty()) {
            ch.write(PacketFAPluginMessage.unregister(removed));
        }

        Set<String> added = new HashSet<>(channels);
        added.removeAll(serverChannels);
        registerChannels(ch::write, added);

        serverChannels.clear();
        serverChannels.addAll(channels);
    }

    private static void registerChannels(Consumer<PacketFAPluginMessage> receiver, Collection<String> channels) {
        if (!channels.isEmpty()) {
            receiver.accept(PacketFAPluginMessage.register(channels));
        }
    }

    @Override
    public void handle(Packet2Handshake handshake) throws Exception {
        throw new CancelSendSignal();
    }

    @Override
    public void handle(PacketFFKick kick) throws Exception {
        ServerInfo def = user.updateAndGetNextServer(target);
        ServerKickEvent event = bungee.getPluginManager().callEvent(new ServerKickEvent(user, target, kick.getMessage(), def, ServerKickEvent.State.CONNECTING));
        if (event.isCancelled() && event.getCancelServer() != null) {
            user.connect(event.getCancelServer(), ServerConnectEvent.Reason.KICK_REDIRECT);
            return;
        }

        if (!user.hasActiveServer()) {
            user.disconnect(event.getKickReason());
        } else {
            user.resetServerJoinQueue();
            String message = bungee.getTranslation("connect_kick") + target.getName() + ": " + event.getKickReason();
            user.sendMessage(message);
        }
    }

    @Override
    public String toString() {
        return "[" + user.getName() + "] <-> ServerConnector [" + target.getName() + "]";
    }
}
