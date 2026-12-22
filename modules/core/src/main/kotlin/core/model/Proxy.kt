/*
 * This file is part of MonadBox - A customized edition of YumeBox.
 *
 * MonadBox is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) YumeLira 2025 - 2026
 * Copyright (c) MonadBox Contributors 2026 - Present
 *
 */

package com.github.nomadboxlab.monadbox.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.nomadboxlab.monadbox.core.util.Parcelizer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable
data class Proxy(
    val name: String,
    val title: String,
    val subtitle: String,
    val type: Type,
    val delay: Int,
    val hidden: Boolean = false,
    val icon: String? = null,
    val rawType: String = "",
) : Parcelable {
    val displayTypeName: String
        get() = if (type == Type.Unknown && rawType.isNotBlank()) rawType else type.name

    // Keep in sync with mihomo's constant.AdapterType and adapter/parser.go.
    @Serializable(with = ProxyTypeSerializer::class)
    enum class Type(val group: Boolean) {
        Direct(false),
        Reject(false),
        RejectDrop(false),
        Compatible(false),
        Pass(false),
        PassRule(false),
        Shadowsocks(false),
        ShadowsocksR(false),
        Snell(false),
        Socks5(false),
        Http(false),
        Vmess(false),
        Vless(false),
        Trojan(false),
        Hysteria(false),
        Hysteria2(false),
        Tuic(false),
        WireGuard(false),
        Dns(false),
        Ssh(false),
        Mieru(false),
        AnyTLS(false),
        Sudoku(false),
        Masque(false),
        TrustTunnel(false),
        Naive(false),
        ShadowQuic(false),
        OpenVPN(false),
        Tailscale(false),
        ZeroTier(false),
        EasyTier(false),
        GostRelay(false),
        Rematch(false),
        Relay(true),
        Selector(true),
        Fallback(true),
        URLTest(true),
        LoadBalance(true),
        Unknown(false);

        companion object {
            fun fromWireName(value: String): Type =
                entries.firstOrNull { it.name == value } ?: Unknown
        }
    }

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int {
        return 0
    }

    companion object CREATOR : Parcelable.Creator<Proxy> {
        override fun createFromParcel(parcel: Parcel): Proxy {
            return Parcelizer.decodeFromParcel(serializer(), parcel)
        }

        override fun newArray(size: Int): Array<Proxy?> {
            return arrayOfNulls(size)
        }
    }
}

object ProxyTypeSerializer : KSerializer<Proxy.Type> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor(
            "com.github.nomadboxlab.monadbox.core.model.Proxy.Type",
            PrimitiveKind.STRING,
        )

    override fun serialize(encoder: Encoder, value: Proxy.Type) {
        encoder.encodeString(value.name)
    }

    override fun deserialize(decoder: Decoder): Proxy.Type =
        Proxy.Type.fromWireName(decoder.decodeString())
}
