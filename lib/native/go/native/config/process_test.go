/*
 * This file is part of MonadBox.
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
 * Copyright (c) MonadBox Contributors 2026 - Present
 */

package config

import (
	"testing"

	mihomoConfig "github.com/metacubex/mihomo/config"
)

func TestPatchDnsAppendsSystemDNS(t *testing.T) {
	cfg := &mihomoConfig.RawConfig{
		DNS: mihomoConfig.RawDNS{
			Enable:                true,
			NameServer:            []string{"223.5.5.5"},
			ProxyServerNameserver: []string{"119.29.29.29"},
			DirectNameServer:      []string{"223.5.5.5"},
		},
		ClashForAndroid: mihomoConfig.RawClashForAndroid{AppendSystemDNS: true},
	}
	if err := patchDns(cfg, ""); err != nil {
		t.Fatalf("patchDns: %v", err)
	}
	for name, servers := range map[string][]string{
		"nameserver":              cfg.DNS.NameServer,
		"proxy-server-nameserver": cfg.DNS.ProxyServerNameserver,
		"direct-nameserver":       cfg.DNS.DirectNameServer,
	} {
		count := 0
		for _, server := range servers {
			if server == "system://" {
				count++
			}
		}
		if count != 1 {
			t.Fatalf("dns.%s system:// count = %d, want 1: %#v", name, count, servers)
		}
	}
}

func TestPatchDnsDoesNotCreateEmptyResolverLists(t *testing.T) {
	cfg := &mihomoConfig.RawConfig{
		DNS: mihomoConfig.RawDNS{
			Enable:     true,
			NameServer: []string{"223.5.5.5"},
		},
		ClashForAndroid: mihomoConfig.RawClashForAndroid{AppendSystemDNS: true},
	}
	if err := patchDns(cfg, ""); err != nil {
		t.Fatalf("patchDns: %v", err)
	}
	if cfg.DNS.ProxyServerNameserver != nil {
		t.Fatalf("proxy-server-nameserver = %#v, want nil", cfg.DNS.ProxyServerNameserver)
	}
	if cfg.DNS.DirectNameServer != nil {
		t.Fatalf("direct-nameserver = %#v, want nil", cfg.DNS.DirectNameServer)
	}
}

func TestPatchDnsDoesNotDuplicateSystemDNSAliases(t *testing.T) {
	cfg := &mihomoConfig.RawConfig{
		DNS: mihomoConfig.RawDNS{
			Enable:                true,
			NameServer:            []string{"system"},
			ProxyServerNameserver: []string{"system://"},
			DirectNameServer:      []string{"dhcp://system"},
		},
		ClashForAndroid: mihomoConfig.RawClashForAndroid{AppendSystemDNS: true},
	}
	if err := patchDns(cfg, ""); err != nil {
		t.Fatalf("patchDns: %v", err)
	}
	if len(cfg.DNS.NameServer) != 1 || cfg.DNS.NameServer[0] != "system" {
		t.Fatalf("nameserver = %#v, want [system]", cfg.DNS.NameServer)
	}
	if len(cfg.DNS.ProxyServerNameserver) != 1 ||
		cfg.DNS.ProxyServerNameserver[0] != "system://" {
		t.Fatalf(
			"proxy-server-nameserver = %#v, want [system://]",
			cfg.DNS.ProxyServerNameserver,
		)
	}
	if len(cfg.DNS.DirectNameServer) != 1 ||
		cfg.DNS.DirectNameServer[0] != "dhcp://system" {
		t.Fatalf("direct-nameserver = %#v, want [dhcp://system]", cfg.DNS.DirectNameServer)
	}
}
