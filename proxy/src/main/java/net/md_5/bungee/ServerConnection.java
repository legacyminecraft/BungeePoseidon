package net.md_5.bungee;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.netty.ChannelWrapper;
import net.md_5.bungee.protocol.packet.DefinedPacket;
import net.md_5.bungee.protocol.packet.PacketFAPluginMessage;
import net.md_5.bungee.protocol.packet.PacketFFKick;

import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@RequiredArgsConstructor
public class ServerConnection implements Server {

    @Getter
    private final ChannelWrapper ch;
    @Getter
    private final BungeeServerInfo info;
    @Getter
    @Setter
    private boolean isObsolete;
    @Getter
    private final Set<String> registeredChannels = new HashSet<>();
    private final Unsafe unsafe = new Unsafe() {
        @Override
        public void sendPacket(DefinedPacket packet) {
            ch.write(packet);
        }
    };

    @Override
    public void sendData(String channel, byte[] data) {
        PacketFAPluginMessage.validateChannel(channel);
        PacketFAPluginMessage.validateData(data);
        unsafe().sendPacket(new PacketFAPluginMessage(channel, data));
    }

    public void trackChannels(PacketFAPluginMessage message) {
        switch (message.getTag()) {
            case PacketFAPluginMessage.REGISTER_CHANNEL -> registeredChannels.addAll(message.readChannels());
            case PacketFAPluginMessage.UNREGISTER_CHANNEL -> registeredChannels.removeAll(message.readChannels());
        }
    }

    @Override
    public synchronized void disconnect(String reason) {
        if (!ch.isClosed()) {
            // TODO: Can we just use a future here?
            unsafe().sendPacket(new PacketFFKick(Util.truncate(reason)));
            ch.getHandle().eventLoop().schedule(new Runnable() {
                @Override
                public void run() {
                    ch.getHandle().close();
                }
            }, 100, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public boolean isConnected() {
        return ch.isConnected();
    }

    @Override
    public InetSocketAddress getAddress() {
        return getInfo().getAddress();
    }

    @Override
    public Unsafe unsafe() {
        return unsafe;
    }
}
