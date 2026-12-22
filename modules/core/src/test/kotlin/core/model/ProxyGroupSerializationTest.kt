/*
 * This file is part of MonadBox.
 *
 * MonadBox is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * MonadBox is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) MonadBox Contributors 2026 - Present
 */

package com.github.nomadboxlab.monadbox.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ProxyGroupSerializationTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun passRuleTypeIsDecodedFromCorePayload() {
        val group =
            json.decodeFromString<ProxyGroup>(
                """
                {
                  "name": "MANUAL",
                  "type": "Selector",
                  "proxies": [
                    {
                      "name": "PASS-RULE",
                      "title": "PASS-RULE",
                      "subtitle": "PassRule",
                      "type": "PassRule",
                      "delay": 0
                    }
                  ],
                  "now": "PASS-RULE"
                }
                """
                    .trimIndent()
            )

        assertEquals(Proxy.Type.Selector, group.type)
        assertEquals(Proxy.Type.PassRule, group.proxies.single().type)
    }

    @Test
    fun naiveTypeIsDecodedFromCorePayload() {
        val group =
            json.decodeFromString<ProxyGroup>(
                """
                {
                  "name": "MANUAL",
                  "type": "Selector",
                  "proxies": [
                    {
                      "name": "NV-01",
                      "title": "NV-01",
                      "subtitle": "Naive",
                      "type": "Naive",
                      "rawType": "Naive",
                      "delay": 0
                    }
                  ],
                  "now": "NV-01"
                }
                """
                    .trimIndent()
            )

        assertEquals(Proxy.Type.Naive, group.proxies.single().type)
    }

    @Test
    fun unknownCoreTypeFallsBackToUnknownAndKeepsRawTypeName() {
        val group =
            json.decodeFromString<ProxyGroup>(
                """
                {
                  "name": "MANUAL",
                  "type": "FutureGroup",
                  "rawType": "FutureGroup",
                  "proxies": [
                    {
                      "name": "FUTURE-01",
                      "title": "FUTURE-01",
                      "subtitle": "FutureProto",
                      "type": "FutureProto",
                      "rawType": "FutureProto",
                      "delay": 0
                    }
                  ],
                  "now": "FUTURE-01"
                }
                """
                    .trimIndent()
            )

        assertEquals(Proxy.Type.Unknown, group.type)
        assertEquals("FutureGroup", group.displayTypeName)
        val proxy = group.proxies.single()
        assertEquals(Proxy.Type.Unknown, proxy.type)
        assertEquals("FutureProto", proxy.displayTypeName)
        assertEquals(
            group,
            json.decodeFromString<ProxyGroup>(json.encodeToString(ProxyGroup.serializer(), group)),
        )
    }
}
