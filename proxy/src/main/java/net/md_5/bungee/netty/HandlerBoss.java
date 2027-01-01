package net.md_5.bungee.netty;

import com.google.common.base.Preconditions;
import com.legacyminecraft.bungeeposeidon.ping.ServerListPingHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.codec.haproxy.HAProxyMessage;
import io.netty.handler.timeout.ReadTimeoutException;
import lombok.Getter;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ListenerInfo;
import net.md_5.bungee.api.event.ClientConnectEvent;
import net.md_5.bungee.connection.CancelSendSignal;
import net.md_5.bungee.connection.InitialHandler;
import net.md_5.bungee.protocol.BadPacketException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.logging.Level;

/**
 * This class is a primitive wrapper for {@link PacketHandler} instances tied to
 * channels to maintain simple states, and only call the required, adapted
 * methods when the channel is connected.
 */
public class HandlerBoss extends ChannelInboundHandlerAdapter {

    private ChannelWrapper channel;
    @Getter
    private PacketHandler handler;
    @Getter
    private ServerListPingHandler pingHandler;
    @Getter
    private boolean rejected;

    public void setHandler(PacketHandler handler) {
        Preconditions.checkArgument(handler != null, "handler");
        this.handler = handler;
    }

    public ServerListPingHandler enablePingProtocol(InitialHandler initialHandler) {
        ListenerInfo listener = initialHandler.getListener();
        InetSocketAddress remoteAddress = this.channel.getClientAddress();
        ServerListPingHandler pingHandler = new ServerListPingHandler(listener, remoteAddress);
        this.pingHandler = pingHandler;
        return pingHandler;
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        if (handler != null) {
            channel = new ChannelWrapper(ctx);
            handler.connected(channel);

            if (!(handler instanceof InitialHandler)) {
                ProxyServer.getInstance().getLogger().log(Level.INFO, "{0} has connected", handler);
            }
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        if (handler != null) {
            handler.disconnected(channel);

            if (!(handler instanceof InitialHandler)) {
                ProxyServer.getInstance().getLogger().log(Level.INFO, "{0} has disconnected", handler);
            }
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (msg instanceof HAProxyMessage proxyMessage) {
            try {
                if (proxyMessage.sourceAddress() != null) {
                    this.channel.setClientAddress(new InetSocketAddress(proxyMessage.sourceAddress(), proxyMessage.sourcePort()));
                }
            } finally {
                proxyMessage.release();
            }

            if (handler instanceof InitialHandler initialHandler) {
                ClientConnectEvent event = new ClientConnectEvent(this.channel.getClientAddress(), initialHandler.getListener());
                if (ProxyServer.getInstance().getPluginManager().callEvent(event).isCancelled()) {
                    this.rejected = true;
                    this.channel.close();
                }
            }
            return;
        }

        if (handler != null) {
            PacketWrapper packet = (PacketWrapper) msg;
            boolean sendPacket = true;
            try {
                if (packet.packet != null) {
                    try {
                        packet.packet.handle(handler);
                    } catch (CancelSendSignal ex) {
                        sendPacket = false;
                    }
                }
                if (sendPacket) {
                    handler.handle(packet);
                }
            } finally {
                packet.trySingleRelease();
            }
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        if (ctx.channel().isActive()) {
            if (cause instanceof ReadTimeoutException) {
                ProxyServer.getInstance().getLogger().log(Level.WARNING, handler + " - read timed out");
            } else if (cause instanceof BadPacketException) {
                ProxyServer.getInstance().getLogger().log(Level.WARNING, handler + " - bad packet ID, are mods in use!?");
            } else if (cause instanceof IOException) {
                ProxyServer.getInstance().getLogger().log(Level.WARNING, handler + " - IOException: " + cause.getMessage());
            } else {
                ProxyServer.getInstance().getLogger().log(Level.SEVERE, handler + " - encountered exception", cause);
            }

            if (handler != null) {
                try {
                    handler.exception(cause);
                } catch (Exception ex) {
                    ProxyServer.getInstance().getLogger().log(Level.SEVERE, handler + " - exception processing exception", ex);
                }
            }

            ctx.close();
        }
    }
}
