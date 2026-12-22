package com.legacyminecraft.bungeeposeidon.ping;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import net.md_5.bungee.protocol.packet.DefinedPacket;
import net.md_5.bungee.protocol.packet.Packet6ATransaction;

import java.util.concurrent.atomic.AtomicLong;

public final class PingCalculator {

    private final Int2LongOpenHashMap pings = new Int2LongOpenHashMap();
    private final AtomicLong ping = new AtomicLong(0);

    public PingCalculator() {
        this.pings.defaultReturnValue(Long.MIN_VALUE);
    }

    public int getPing() {
        return (int) (this.ping.get() / 1_000_000);
    }

    public void onSendPacket(DefinedPacket definedPacket) {
        if (definedPacket instanceof Packet6ATransaction packet && isPingPacket(packet)) {
            synchronized (this.pings) {
                this.pings.put(packet.getActionId(), System.nanoTime());
            }
        }
    }

    public void onReceivePacket(DefinedPacket definedPacket) {
        if (definedPacket instanceof Packet6ATransaction packet && isPongPacket(packet)) {
            long now = System.nanoTime();
            long start;
            synchronized (this.pings) {
                start = this.pings.remove(packet.getActionId());
            }
            if (start != Long.MIN_VALUE) {
                long delta = now - start;
                this.ping.updateAndGet(ping -> (ping * 3 + delta) / 4);
            }
        }
    }

    private static boolean isPingPacket(Packet6ATransaction packet) {
        return packet.getWindowId() == 0 && packet.getActionId() < 0 && !packet.isAccepted();
    }

    private static boolean isPongPacket(Packet6ATransaction packet) {
        return packet.getWindowId() == 0 && packet.getActionId() < 0 && packet.isAccepted();
    }
}
