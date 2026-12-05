package com.github.aeddddd.ae2enhanced.network.packet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import com.github.aeddddd.ae2enhanced.client.ClientPersonalDimensionRules;
import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionTeamInfo;

/**
 * discriminator 77 的线上往返与客户端缓存语义。
 *
 * <p>协议布局（protocol-v1.tsv）：displayName:utf8 + memberCount:ubyte
 * + teamAvailable:boolean + layoutApplies:boolean。包本身没有测试用 getter，
 * 解码结果经真实消费路径 {@code Handler.onMessage} 写入
 * {@link ClientPersonalDimensionRules} 后再断言。</p>
 */
class PacketPrivateDimensionTeamInfoTest {

    @BeforeEach
    void clearClientCache() {
        ClientPacketHandlers.register(ClientPacketHandlers.DIMENSION_TEAM_INFO,
                value -> ClientPersonalDimensionRules.updateTeamInfo((PrivateDimensionTeamInfo) value));
        ClientPersonalDimensionRules.updateTeamInfo(null);
    }

    /** 序列化指定快照，返回读指针在 0 的缓冲区。 */
    private static ByteBuf write(PrivateDimensionTeamInfo info) {
        ByteBuf buf = Unpooled.buffer();
        new PacketPrivateDimensionTeamInfo(info).toBytes(buf);
        return buf;
    }

    /** 从缓冲区解码并通过真实 Handler 写入客户端缓存，返回缓存值。 */
    private static PrivateDimensionTeamInfo decodeThroughClient(ByteBuf wire) {
        PacketPrivateDimensionTeamInfo packet = new PacketPrivateDimensionTeamInfo();
        packet.fromBytes(wire);
        new PacketPrivateDimensionTeamInfo.Handler().onMessage(packet, null);
        return ClientPersonalDimensionRules.teamInfo();
    }

    private static PrivateDimensionTeamInfo roundTrip(PrivateDimensionTeamInfo info) {
        return decodeThroughClient(write(info));
    }

    private static void assertTeamInfo(PrivateDimensionTeamInfo actual, String displayName, int memberCount,
                                       boolean teamAvailable, boolean layoutApplies) {
        assertThat(actual.displayName).isEqualTo(displayName);
        assertThat(actual.memberCount).isEqualTo(memberCount);
        assertThat(actual.teamAvailable).isEqualTo(teamAvailable);
        assertThat(actual.layoutApplies).isEqualTo(layoutApplies);
    }

    @Test
    void roundTripKeepsChineseDisplayNameAndAllFlags() {
        String displayName = "联合维度·Ω·チーム·🌍";
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo(displayName, 12, true, false)),
                displayName, 12, true, false);
    }

    @Test
    void emptyPlaceholderRoundTripsAsOfflineSnapshot() {
        assertTeamInfo(roundTrip(PrivateDimensionTeamInfo.empty()), "", 0, false, true);
    }

    @Test
    void wireUsesVarIntUtf8LengthThenUbyteAndBooleans() {
        String displayName = "联队"; // 2 个字符，UTF-8 占 6 字节
        ByteBuf wire = write(new PrivateDimensionTeamInfo(displayName, 3, true, false));

        // 1 字节 VarInt 长度前缀 + 6 字节 UTF-8 + 1 字节 ubyte + 2 字节 boolean
        assertThat(wire.readableBytes()).isEqualTo(10);
        assertThat(wire.getByte(0) & 0xFF).isEqualTo(6);
        assertThat(wire.getByte(7)).isEqualTo((byte) 3);
        assertThat(wire.getByte(8)).isEqualTo((byte) 1);
        assertThat(wire.getByte(9)).isEqualTo((byte) 0);

        PrivateDimensionTeamInfo decoded = decodeThroughClient(wire);

        assertTeamInfo(decoded, displayName, 3, true, false);
        assertThat(wire.isReadable()).isFalse();
    }

    @Test
    void longChineseDisplayNameUsesTwoByteVarIntLength() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < 70; i++) {
            builder.append('队'); // 每字 3 字节，共 210 字节
        }
        String displayName = builder.toString();
        ByteBuf wire = write(new PrivateDimensionTeamInfo(displayName, 5, false, true));

        // VarInt(210) = 0xD2 0x01，后接 210 字节 UTF-8、1 字节 ubyte、2 字节 boolean
        assertThat(wire.readableBytes()).isEqualTo(215);
        assertThat(wire.getByte(0) & 0xFF).isEqualTo(0xD2);
        assertThat(wire.getByte(1) & 0xFF).isEqualTo(0x01);

        assertThat(decodeThroughClient(wire).displayName).isEqualTo(displayName);
    }

    @Test
    void memberCountRoundTripsAcrossUnsignedByteRange() {
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo("team", 0, false, true)), "team", 0, false, true);
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo("team", 7, false, false)), "team", 7, false, false);
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo("team", 1, true, false)), "team", 1, true, false);
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo("team", 255, true, true)), "team", 255, true, true);
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo("team", 256, true, true)), "team", 255, true, true);
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo("team", Integer.MAX_VALUE, true, true)),
                "team", 255, true, true);
        assertTeamInfo(roundTrip(new PrivateDimensionTeamInfo("team", -1, true, true)), "team", 0, true, true);
    }

    @Test
    void truncatedFrameIsRejected() {
        ByteBuf wire = write(new PrivateDimensionTeamInfo("截断", 3, true, false));
        wire.writerIndex(wire.writerIndex() - 1);

        assertThatThrownBy(() -> decodeThroughClient(wire)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void handlerReplacesClientCacheWholesale() {
        decodeThroughClient(write(new PrivateDimensionTeamInfo("大队", 200, true, false)));
        assertTeamInfo(ClientPersonalDimensionRules.teamInfo(), "大队", 200, true, false);

        decodeThroughClient(write(new PrivateDimensionTeamInfo("新队", 1, false, true)));

        // 先大后小：displayName、memberCount 与两个布尔都必须整体替换，不保留旧值
        assertTeamInfo(ClientPersonalDimensionRules.teamInfo(), "新队", 1, false, true);
    }

    @Test
    void nullCacheUpdateFallsBackToEmptySnapshot() {
        ClientPersonalDimensionRules.updateTeamInfo(new PrivateDimensionTeamInfo("队", 9, true, false));

        ClientPersonalDimensionRules.updateTeamInfo(null);

        assertTeamInfo(ClientPersonalDimensionRules.teamInfo(), "", 0, false, true);
    }
}
