package net.md_5.bungee.connection;

import net.md_5.bungee.BungeeCord;
import net.md_5.bungee.EntityMap;
import net.md_5.bungee.UserConnection;
import net.md_5.bungee.Util;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.event.ChatEvent;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.netty.ChannelWrapper;
import net.md_5.bungee.netty.PacketHandler;
import net.md_5.bungee.netty.PacketWrapper;
import net.md_5.bungee.protocol.packet.Packet3Chat;
import net.md_5.bungee.protocol.packet.Packet6ATransaction;
import net.md_5.bungee.protocol.packet.PacketFAPluginMessage;

public class UpstreamBridge extends PacketHandler {

    private final ProxyServer bungee;
    private final UserConnection con;

    public UpstreamBridge(ProxyServer bungee, UserConnection con) {
        this.bungee = bungee;
        this.con = con;
    }

    @Override
    public void exception(Throwable t) throws Exception {
        con.disconnect(Util.exception(t));
    }

    @Override
    public void disconnected(ChannelWrapper channel) throws Exception {
        // We lost connection to the client
        PlayerDisconnectEvent event = new PlayerDisconnectEvent(con);
        bungee.getPluginManager().callEvent(event);
        BungeeCord.getInstance().removeConnection(con);

        if (con.getServer() != null) {
            con.getServer().disconnect("Quitting");
        }
    }

    @Override
    public void handle(PacketWrapper packet) throws Exception {
        EntityMap.rewrite(packet.buf, con.getClientEntityId(), con.getServerEntityId());
        if (con.getServer() != null) {
            con.getServer().getCh().write(packet);
        }
    }

    @Override
    public void handle(Packet3Chat chat) throws Exception {
        if (con.getServer() == null) {
            throw new CancelSendSignal();
        }

        ChatEvent chatEvent = new ChatEvent(con, con.getServer(), chat.getMessage());
        if (!bungee.getPluginManager().callEvent(chatEvent).isCancelled()) {
            chat.setMessage(chatEvent.getMessage());
            if (!chatEvent.isCommand() || !bungee.getPluginManager().dispatchCommand(con, chat.getMessage().substring(1))) {
                con.getServer().unsafe().sendPacket(chat);
            }
        }
        throw new CancelSendSignal();
    }

    @Override
    public void handle(Packet6ATransaction transaction) throws Exception {
        con.getPingCalculator().onReceivePacket(transaction);
    }

    @Override
    public void handle(PacketFAPluginMessage pluginMessage) {
        if (InitialHandler.isProxyOnlyChannel(pluginMessage.getTag())) {
            throw new CancelSendSignal();
        }

        PluginMessageEvent event = new PluginMessageEvent(con, con.getServer(), pluginMessage.getTag(), pluginMessage.getData().clone());
        if (bungee.getPluginManager().callEvent(event).isCancelled()) {
            throw new CancelSendSignal();
        }

        con.getPendingConnection().relayMessage(pluginMessage);

        // Servers which don't know the packet would disconnect the player
        if (con.getServer() == null || !con.getServer().getInfo().supportsPluginMessages()) {
            throw new CancelSendSignal();
        }

        InitialHandler.keepProxyChannels(pluginMessage, con.getServer());
    }

    @Override
    public String toString() {
        return "[" + con.getName() + "] -> UpstreamBridge";
    }
}
