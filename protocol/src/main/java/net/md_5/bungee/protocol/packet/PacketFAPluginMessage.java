package net.md_5.bungee.protocol.packet;

import io.netty.buffer.ByteBuf;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Getter
@ToString
@EqualsAndHashCode(callSuper = false)
public class PacketFAPluginMessage extends DefinedPacket {

    public static final int MAX_CHANNEL_LENGTH = 127;
    public static final int MAX_DATA_LENGTH = Short.MAX_VALUE;
    public static final String BUNGEE_CHANNEL = "BungeeCord";
    public static final String REGISTER_CHANNEL = "REGISTER";
    public static final String UNREGISTER_CHANNEL = "UNREGISTER";

    private String tag;
    private byte[] data;

    private PacketFAPluginMessage() {
        super(0xFA);
    }

    public PacketFAPluginMessage(String tag, byte[] data) {
        this();
        this.tag = tag;
        this.data = data;
    }

    public static PacketFAPluginMessage register(Collection<String> channels) {
        return new PacketFAPluginMessage(REGISTER_CHANNEL, String.join("\0", channels).getBytes(StandardCharsets.UTF_8));
    }

    public static PacketFAPluginMessage unregister(Collection<String> channels) {
        return new PacketFAPluginMessage(UNREGISTER_CHANNEL, String.join("\0", channels).getBytes(StandardCharsets.UTF_8));
    }

    public static void validateChannel(String channel) {
        Objects.requireNonNull(channel, "channel");
        if (channel.isEmpty()) {
            throw new IllegalArgumentException("Channel name cannot be empty");
        }
        if (channel.indexOf('\0') != -1) {
            throw new IllegalArgumentException("Channel name cannot contain null characters");
        }
        if (channel.length() > MAX_CHANNEL_LENGTH) {
            throw new IllegalArgumentException("Channel name too long");
        }
    }

    public static void validateData(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_DATA_LENGTH) {
            throw new IllegalArgumentException("Data cannot be longer than " + MAX_DATA_LENGTH + " bytes (got " + data.length + " bytes)");
        }
    }

    public Set<String> readChannels() {
        return Arrays.stream(new String(data, StandardCharsets.UTF_8).split("\0"))
                .filter(channel -> !channel.isEmpty())
                .collect(Collectors.toSet());
    }

    @Override
    public void read(ByteBuf buf) {
        tag = readString(buf, MAX_CHANNEL_LENGTH);
        data = readArray(buf);
    }

    @Override
    public void write(ByteBuf buf) {
        writeString(tag, buf);
        writeArray(data, buf);
    }

    @Override
    public void handle(AbstractPacketHandler handler) throws Exception {
        handler.handle(this);
    }
}
