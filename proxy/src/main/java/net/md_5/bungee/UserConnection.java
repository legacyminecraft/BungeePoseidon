package net.md_5.bungee;

import com.google.common.base.MoreObjects;
import com.google.common.base.Preconditions;
import com.legacyminecraft.bungeeposeidon.api.profile.PlayerProfile;
import com.legacyminecraft.bungeeposeidon.api.util.TextWrapper;
import com.legacyminecraft.bungeeposeidon.ping.PingCalculator;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelOption;
import io.netty.util.internal.PlatformDependent;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import net.md_5.bungee.api.Callback;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.ServerConnectRequest;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PermissionCheckEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.connection.InitialHandler;
import net.md_5.bungee.netty.ChannelWrapper;
import net.md_5.bungee.netty.HandlerBoss;
import net.md_5.bungee.netty.PacketWrapper;
import net.md_5.bungee.netty.PipelineUtils;
import net.md_5.bungee.protocol.packet.DefinedPacket;
import net.md_5.bungee.protocol.packet.Packet3Chat;
import net.md_5.bungee.protocol.packet.PacketFAPluginMessage;
import net.md_5.bungee.protocol.packet.PacketFFKick;
import net.md_5.bungee.util.CaseInsensitiveSet;

import java.net.InetSocketAddress;
import java.nio.channels.ClosedChannelException;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.logging.Level;

@RequiredArgsConstructor
public final class UserConnection implements ProxiedPlayer {

    /*========================================================================*/
    @NonNull
    private final ProxyServer bungee;
    @NonNull
    private final ChannelWrapper ch;
    @Getter
    @NonNull
    private final PlayerProfile profile;
    @Getter
    private final InitialHandler pendingConnection;
    /*========================================================================*/
    @Getter
    @Setter
    private ServerConnection server;
    @Getter
    private final Object switchMutex = new Object();
    @Getter
    private final Collection<ServerInfo> pendingConnects = new HashSet<>();
    private Queue<String> serverJoinQueue;
    @Getter
    private final PingCalculator pingCalculator = new PingCalculator();
    /*========================================================================*/
    @Getter
    @Setter
    private ServerInfo reconnectServer;
    /*========================================================================*/
    private final Collection<String> groups = new CaseInsensitiveSet();
    private final Collection<String> permissions = new CaseInsensitiveSet();
    /*========================================================================*/
    @Getter
    @Setter
    private int clientEntityId;
    @Getter
    @Setter
    private int serverEntityId;
    /*========================================================================*/
    private final Unsafe unsafe = new Unsafe() {
        @Override
        public void sendPacket(DefinedPacket packet) {
            ch.write(packet);
        }
    };

    public void init() {
        Collection<String> g = bungee.getConfigurationAdapter().getGroups(getName());
        g.addAll(bungee.getConfigurationAdapter().getGroups(getUniqueId().toString()));
        for (String s : g) {
            addGroups(s);
        }
    }

    public void sendPacket(PacketWrapper packet) {
        ch.write(packet);
    }

    @Deprecated
    public boolean isActive() {
        return isConnected();
    }

    @Override
    public boolean isConnected() {
        return ch.isConnected();
    }

    public boolean hasActiveServer() {
        return server != null && !server.isObsolete();
    }

    @Override
    public void connect(ServerInfo target) {
        connect(target, null, ServerConnectEvent.Reason.PLUGIN);
    }

    @Override
    public void connect(ServerInfo target, ServerConnectEvent.Reason reason) {
        connect(target, null, false, reason);
    }

    @Override
    public void connect(ServerInfo target, Callback<Boolean> callback) {
        connect(target, callback, false, ServerConnectEvent.Reason.PLUGIN);
    }

    @Override
    public void connect(ServerInfo target, Callback<Boolean> callback, ServerConnectEvent.Reason reason) {
        connect(target, callback, false, reason);
    }

    public void connectNow(ServerInfo target, ServerConnectEvent.Reason reason) {
        connect(target, reason);
    }

    public void connect(ServerInfo info, Callback<Boolean> callback, boolean retry, ServerConnectEvent.Reason reason) {
        Preconditions.checkNotNull(info, "info");

        ServerConnectRequest.Builder builder = ServerConnectRequest.builder().target(info).reason(reason).retry(retry);
        if (callback != null) {
            builder.callback((result, error) -> callback.done(result == ServerConnectRequest.Result.SUCCESS, error));
        }

        connect(builder.build());
    }

    @Override
    public void connect(ServerConnectRequest request) {
        Preconditions.checkNotNull(request, "request");

        ch.scheduleIfNecessary(() -> connect0(request));
    }

    private void connect0(ServerConnectRequest request) {
        if (!isConnected()) {
            completeRequest(request, ServerConnectRequest.Result.FAIL, new ClosedChannelException());
            return;
        }

        if (request.getConnectTimeout() < 0) {
            request.setConnectTimeout(BungeeCord.getInstance().config.getServerConnectTimeout());
        }

        ServerConnectEvent event = new ServerConnectEvent(this, request.getTarget(), request.getReason(), request);
        if (bungee.getPluginManager().callEvent(event).isCancelled()) {
            completeRequest(request, ServerConnectRequest.Result.EVENT_CANCEL, null);
            return;
        }

        final BungeeServerInfo target = (BungeeServerInfo) event.getTarget(); // Update in case the event changed target

        if (getServer() != null && Objects.equals(getServer().getInfo(), target)) {
            sendMessage(bungee.getTranslation("already_connected"));
            completeRequest(request, ServerConnectRequest.Result.ALREADY_CONNECTED, null);
            return;
        }
        if (pendingConnects.contains(target)) {
            sendMessage(bungee.getTranslation("already_connecting"));
            completeRequest(request, ServerConnectRequest.Result.ALREADY_CONNECTING, null);
            return;
        }

        pendingConnects.add(target);

        ChannelFutureListener listener = new ChannelFutureListener() {
            @Override
            public void operationComplete(ChannelFuture future) throws Exception {
                if (!future.isSuccess()) {
                    future.channel().close();
                    pendingConnects.remove(target);

                    ServerInfo def = request.isRetry() ? updateAndGetNextServer(target) : null;
                    if (def != null && (getServer() == null || def != getServer().getInfo())) {
                        sendMessage(bungee.getTranslation("fallback_lobby"));
                        connect(def, null, true, ServerConnectEvent.Reason.LOBBY_FALLBACK);
                    } else {
                        String message = bungee.getTranslation("fallback_kick") + future.cause().getClass().getName();
                        if (!hasActiveServer()) {
                            disconnect(message);
                        } else {
                            resetServerJoinQueue();
                            sendMessage(message);
                        }
                    }
                    completeRequest(request, ServerConnectRequest.Result.FAIL, future.cause());
                } else {
                    future.channel().pipeline().get(HandlerBoss.class).setHandler(new ServerConnector(bungee, UserConnection.this, target));
                    completeRequest(request, ServerConnectRequest.Result.SUCCESS, null);
                }
            }
        };
        Bootstrap b = new Bootstrap()
                .channel(PipelineUtils.getChannelType())
                .group(ch.getHandle().eventLoop())
                .handler(bungee.unsafe().getBackendChannelInitializer().getChannelInitializer())
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, request.getConnectTimeout())
                .remoteAddress(target.getAddress());
        // Windows is bugged, multi homed users will just have to live with random connecting IPs
        if (getPendingConnection().getListener().isSetLocalAddress() && !PlatformDependent.isWindows()) {
            b.localAddress(getPendingConnection().getListener().getHost().getHostString(), 0);
        }
        b.connect().addListener(listener);
    }

    private void completeRequest(ServerConnectRequest request, ServerConnectRequest.Result result, Throwable error) {
        if (request.getCallback() == null) {
            return;
        }

        try {
            request.getCallback().done(result, error);
        } catch (Throwable t) {
            bungee.getLogger().log(Level.SEVERE, "Error in connect callback for " + getName(), t);
        }
    }

    public ServerInfo updateAndGetNextServer(ServerInfo currentTarget) {
        if (serverJoinQueue == null) {
            serverJoinQueue = new ArrayDeque<>(getPendingConnection().getListener().getServerPriority());
        }

        while (!serverJoinQueue.isEmpty()) {
            ServerInfo candidate = bungee.getServerInfo(serverJoinQueue.remove());
            // The server that the player has just lost is not worth trying again
            boolean lost = server != null && server.isObsolete() && Objects.equals(server.getInfo(), candidate);
            if (candidate != null && !candidate.equals(currentTarget) && !lost) {
                return candidate;
            }
        }

        return null;
    }

    public void resetServerJoinQueue() {
        serverJoinQueue = null;
    }

    @Override
    public synchronized void disconnect(String reason) {
        if (ch.getHandle().isActive()) {
            bungee.getLogger().log(Level.INFO, "[" + getName() + "] disconnected with: " + reason);
            unsafe().sendPacket(new PacketFFKick(Util.truncate(reason)));
            ch.close();
            if (server != null) {
                server.disconnect("Quitting");
            }
        }
    }

    @Override
    public void chat(String message) {
        Preconditions.checkState(server != null, "Not connected to server");
        server.getCh().write(new Packet3Chat(message));
    }

    @Override
    public void sendMessage(String message) {
        for (String line : TextWrapper.wrapText(message)) {
            unsafe().sendPacket(new Packet3Chat(line));
        }
    }

    @Override
    public void sendMessages(String... messages) {
        for (String message : messages) {
            sendMessage(message);
        }
    }

    @Override
    public String getName() {
        return this.profile.getName();
    }

    @Override
    public UUID getUniqueId() {
        return this.profile.getUniqueId();
    }

    @Override
    public PlayerProfile getPlayerProfile() {
        return this.profile;
    }

    @Override
    public boolean isAuthenticated() {
        return this.pendingConnection.isAuthenticated();
    }

    @Override
    public int getPing() {
        return this.pingCalculator.getPing();
    }

    @Override
    public void sendData(String channel, byte[] data) {
        PacketFAPluginMessage.validateChannel(channel);
        PacketFAPluginMessage.validateData(data);
        unsafe().sendPacket(new PacketFAPluginMessage(channel, data));
    }

    @Override
    public InetSocketAddress getAddress() {
        return ch.getClientAddress();
    }

    @Override
    public Collection<String> getGroups() {
        return Collections.unmodifiableCollection(groups);
    }

    @Override
    public void addGroups(String... groups) {
        for (String group : groups) {
            this.groups.add(group);
            for (String permission : bungee.getConfigurationAdapter().getPermissions(group)) {
                setPermission(permission, true);
            }
        }
    }

    @Override
    public void removeGroups(String... groups) {
        for (String group : groups) {
            this.groups.remove(group);
            for (String permission : bungee.getConfigurationAdapter().getPermissions(group)) {
                setPermission(permission, false);
            }
        }
    }

    @Override
    public boolean hasPermission(String permission) {
        return bungee.getPluginManager().callEvent(new PermissionCheckEvent(this, permission, permissions.contains(permission))).hasPermission();
    }

    @Override
    public void setPermission(String permission, boolean value) {
        if (value) {
            permissions.add(permission);
        } else {
            permissions.remove(permission);
        }
    }

    @Override
    public Collection<String> getPermissions() {
        return Collections.unmodifiableCollection(permissions);
    }

    @Override
    public String toString() {
        return MoreObjects.toStringHelper(this)
                .add("id", this.profile.getUniqueId())
                .add("name", this.profile.getName())
                .toString();
    }

    @Override
    public Unsafe unsafe() {
        return unsafe;
    }
}
