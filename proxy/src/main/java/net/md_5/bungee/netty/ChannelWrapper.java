package net.md_5.bungee.netty;

import com.google.common.base.Preconditions;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import lombok.Getter;
import lombok.Setter;

import java.net.InetSocketAddress;

public class ChannelWrapper {

    private final Channel ch;
    @Getter
    @Setter
    private InetSocketAddress clientAddress;
    @Getter
    private volatile boolean closed;

    public ChannelWrapper(ChannelHandlerContext ctx) {
        this.ch = ctx.channel();
        this.clientAddress = (InetSocketAddress) this.ch.remoteAddress();
    }

    public boolean isConnected() {
        return !closed && ch.isActive();
    }

    public synchronized void write(Object packet) {
        if (!closed) {
            if (packet instanceof PacketWrapper) {
                ((PacketWrapper) packet).setReleased(true);
                ch.write(((PacketWrapper) packet).buf);
            } else {
                ch.write(packet);
            }
            ch.flush();
        }
    }

    public synchronized void close() {
        if (!closed) {
            closed = true;
            ch.flush();
            ch.close();
        }
    }

    public void addBefore(String baseName, String name, ChannelHandler handler) {
        Preconditions.checkState(ch.eventLoop().inEventLoop(), "cannot add handler outside of event loop");
        ch.pipeline().flush();
        ch.pipeline().addBefore(baseName, name, handler);
    }

    public void scheduleIfNecessary(Runnable task) {
        if (ch.eventLoop().inEventLoop()) {
            task.run();
            return;
        }

        ch.eventLoop().submit(task).addListener(future -> {
            if (!future.isSuccess()) {
                ch.pipeline().fireExceptionCaught(future.cause());
            }
        });
    }

    public Channel getHandle() {
        return ch;
    }
}
