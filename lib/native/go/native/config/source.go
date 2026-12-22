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
	"os"
	"path/filepath"
	"strings"

	"gopkg.in/yaml.v3"
)

// QueryProxyGroupsFromSourceYaml builds a stopped-runtime preview directly from the
// profile's source config.yaml. It only performs a generic YAML parse instead of a
// full mihomo typed parse, so mode switches stay fast even for very large configs.
//
// Inline proxy-provider payloads and providers whose files are already cached on
// disk are expanded; remote providers without a local cache are represented by
// their provider name so the config structure stays visible.
func QueryProxyGroupsFromSourceYaml(
	yamlText string,
	profileDir string,
	excludeNotSelectable bool,
	includeGlobal bool,
) ([]*ProxyGroup, error) {
	var root map[string]any
	if err := yaml.Unmarshal([]byte(yamlText), &root); err != nil {
		return nil, err
	}

	directTypes := map[string]string{}
	for _, raw := range asStringSlice(root["proxies"]) {
		node, ok := asStringMap(raw)
		if !ok {
			continue
		}
		name := strings.TrimSpace(asString(node["name"]))
		if name == "" {
			continue
		}
		directTypes[name] = asString(node["type"])
	}

	groupTypes := map[string]sourceGroupInfo{}
	for _, raw := range asStringSlice(root["proxy-groups"]) {
		group, ok := asStringMap(raw)
		if !ok {
			continue
		}
		name := strings.TrimSpace(asString(group["name"]))
		if name == "" {
			continue
		}
		rawType := strings.TrimSpace(asString(group["type"]))
		groupTypes[name] = sourceGroupInfo{
			normalizedType: normalizeGroupType(rawType),
			rawType:        rawType,
		}
	}

	providers := map[string][]sourceNode{}
	for name, raw := range asMap(root["proxy-providers"]) {
		provider, ok := asStringMap(raw)
		if !ok {
			continue
		}
		nodes := parseSourceProviderNodes(provider, profileDir)
		if len(nodes) > 0 {
			providers[name] = nodes
		}
	}

	groups := make([]*ProxyGroup, 0, len(groupTypes)+1)
	if includeGlobal {
		// Mirror the runtime GLOBAL group: builtin DIRECT/REJECT are always the
		// first two entries, followed by the config's top-level proxies/groups.
		globalProxies := make([]*Proxy, 0, len(directTypes)+len(groupTypes)+2)
		globalProxies = append(globalProxies, sourceProxy("DIRECT", ""), sourceProxy("REJECT", ""))
		globalProxies = append(globalProxies, sourceTopLevelProxies(root, directTypes, groupTypes)...)
		groups = append(groups, &ProxyGroup{
			Name:    "GLOBAL",
			Type:    "Selector",
			RawType: "Selector",
			Now:     "",
			Proxies: globalProxies,
		})
	}

	for _, raw := range asStringSlice(root["proxy-groups"]) {
		group, ok := asStringMap(raw)
		if !ok {
			continue
		}
		name := strings.TrimSpace(asString(group["name"]))
		if name == "" || strings.EqualFold(name, "GLOBAL") {
			continue
		}
		groupInfo := groupTypes[name]
		if excludeNotSelectable && groupInfo.normalizedType != "Selector" {
			continue
		}
		groups = append(groups, &ProxyGroup{
			Name:    name,
			Type:    groupInfo.normalizedType,
			RawType: groupInfo.rawType,
			Now:     asString(group["now"]),
			Hidden:  asBool(group["hidden"]),
			Icon:    asString(group["icon"]),
			Proxies: buildSourceGroupProxies(group["proxies"], directTypes, groupTypes, providers),
		})
	}

	return groups, nil
}

type sourceNode struct {
	name    string
	rawType string
}

type sourceGroupInfo struct {
	normalizedType string
	rawType        string
}

func parseSourceProviderNodes(provider map[string]any, profileDir string) []sourceNode {
	var rawNodes []any
	if payload, ok := provider["payload"].([]any); ok {
		rawNodes = payload
	} else {
		// Resolve the cache location the same way the compiled runtime config
		// does (override.go): path providers land at
		// <profileDir>/providers/<path>, url providers at
		// <profileDir>/providers/proxies/<md5(url)>.
		var resolved string
		if path := strings.TrimSpace(asString(provider["path"])); path != "" {
			resolved = filepath.Join(profileDir, "providers", resolveAsRoot(path))
		} else if url := strings.TrimSpace(asString(provider["url"])); url != "" {
			resolved = filepath.Join(profileDir, "providers", "proxies", md5Hex(url))
		}
		if resolved != "" {
			if content, err := os.ReadFile(resolved); err == nil {
				var doc map[string]any
				if err := yaml.Unmarshal(content, &doc); err == nil {
					rawNodes = asStringSlice(doc["proxies"])
				}
			}
		}
	}
	return parseSourceNodes(rawNodes)
}

func parseSourceNodes(rawNodes []any) []sourceNode {
	nodes := make([]sourceNode, 0, len(rawNodes))
	for _, raw := range rawNodes {
		node, ok := asStringMap(raw)
		if !ok {
			continue
		}
		name := strings.TrimSpace(asString(node["name"]))
		if name == "" {
			continue
		}
		nodes = append(nodes, sourceNode{name: name, rawType: asString(node["type"])})
	}
	return nodes
}

func buildSourceGroupProxies(
	raw any,
	directTypes map[string]string,
	groupTypes map[string]sourceGroupInfo,
	providers map[string][]sourceNode,
) []*Proxy {
	result := make([]*Proxy, 0, 64)
	for _, rawEntry := range asStringSlice(raw) {
		name := ""
		rawType := ""
		switch entry := rawEntry.(type) {
		case string:
			name = strings.TrimSpace(entry)
		case map[string]any:
			name = strings.TrimSpace(asString(entry["name"]))
			rawType = asString(entry["type"])
		}
		if name == "" {
			continue
		}
		if nodes, ok := providers[name]; ok {
			for _, node := range nodes {
				result = append(result, sourceProxy(node.name, node.rawType))
			}
			continue
		}
		if groupInfo, ok := groupTypes[name]; ok {
			result = append(result, sourceGroupProxy(name, groupInfo.normalizedType, groupInfo.rawType))
			continue
		}
		if rawType == "" {
			rawType = directTypes[name]
		}
		result = append(result, sourceProxy(name, rawType))
	}
	return result
}

func sourceTopLevelProxies(
	root map[string]any,
	directTypes map[string]string,
	groupTypes map[string]sourceGroupInfo,
) []*Proxy {
	result := make([]*Proxy, 0, len(directTypes)+len(groupTypes))
	for _, raw := range asStringSlice(root["proxies"]) {
		node, ok := asStringMap(raw)
		if !ok {
			continue
		}
		name := strings.TrimSpace(asString(node["name"]))
		if name == "" {
			continue
		}
		result = append(result, sourceProxy(name, asString(node["type"])))
	}
	for _, raw := range asStringSlice(root["proxy-groups"]) {
		group, ok := asStringMap(raw)
		if !ok {
			continue
		}
		name := strings.TrimSpace(asString(group["name"]))
		if name == "" {
			continue
		}
		groupInfo := groupTypes[name]
		result = append(result, sourceGroupProxy(name, groupInfo.normalizedType, groupInfo.rawType))
	}
	return result
}

func sourceProxy(name, rawType string) *Proxy {
	rawType = strings.TrimSpace(rawType)
	normalized := normalizeProxyType(rawType)
	if normalized == "Unknown" {
		// Builtin proxies (DIRECT/REJECT/...) are not listed in the proxies
		// section, so fall back to mapping the node name itself.
		normalized = normalizeBuiltinProxyName(name)
	}
	subtitle := normalized
	if normalized == "Unknown" && rawType != "" {
		subtitle = rawType
	}
	return &Proxy{
		Name:     name,
		Title:    name,
		Subtitle: subtitle,
		Type:     normalized,
		RawType:  rawType,
	}
}

func sourceGroupProxy(name, groupType, rawType string) *Proxy {
	return &Proxy{
		Name:     name,
		Title:    name,
		Subtitle: groupType,
		Type:     groupType,
		RawType:  rawType,
	}
}

// normalizeBuiltinProxyName maps mihomo's reserved builtin proxy names to the
// UI enum. Only these names are accepted as builtins by the core; ordinary node
// names must not be interpreted as proxy types.
func normalizeBuiltinProxyName(name string) string {
	switch strings.ToUpper(strings.TrimSpace(name)) {
	case "DIRECT":
		return "Direct"
	case "REJECT":
		return "Reject"
	case "REJECT-DROP":
		return "RejectDrop"
	case "COMPATIBLE":
		return "Compatible"
	case "PASS":
		return "Pass"
	case "PASS-RULE":
		return "PassRule"
	default:
		return "Unknown"
	}
}

// normalizeGroupType maps a raw clash YAML group type to the UI enum name.
// mihomo's outboundgroup parser only accepts select/url-test/fallback/load-balance.
func normalizeGroupType(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "select":
		return "Selector"
	case "url-test":
		return "URLTest"
	case "fallback":
		return "Fallback"
	case "load-balance":
		return "LoadBalance"
	default:
		return "Unknown"
	}
}

// normalizeProxyType maps a raw clash YAML type to the UI enum name used by the
// native runtime (Proxy.Type in the Android app). It mirrors the node types
// accepted by mihomo's adapter/parser.go; unknown types map to "Unknown".
func normalizeProxyType(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "direct":
		return "Direct"
	case "reject":
		return "Reject"
	case "ss":
		return "Shadowsocks"
	case "ssr":
		return "ShadowsocksR"
	case "snell":
		return "Snell"
	case "socks5":
		return "Socks5"
	case "http":
		return "Http"
	case "vmess":
		return "Vmess"
	case "vless":
		return "Vless"
	case "trojan":
		return "Trojan"
	case "hysteria":
		return "Hysteria"
	case "hysteria2":
		return "Hysteria2"
	case "tuic":
		return "Tuic"
	case "wireguard":
		return "WireGuard"
	case "dns":
		return "Dns"
	case "ssh":
		return "Ssh"
	case "mieru":
		return "Mieru"
	case "anytls":
		return "AnyTLS"
	case "sudoku":
		return "Sudoku"
	case "masque":
		return "Masque"
	case "trusttunnel":
		return "TrustTunnel"
	case "naive":
		return "Naive"
	case "shadowquic":
		return "ShadowQuic"
	case "openvpn":
		return "OpenVPN"
	case "tailscale":
		return "Tailscale"
	case "zerotier":
		return "ZeroTier"
	case "easytier":
		return "EasyTier"
	case "gost-relay":
		return "GostRelay"
	case "rematch":
		return "Rematch"
	default:
		return "Unknown"
	}
}

func asMap(value any) map[string]any {
	m, _ := value.(map[string]any)
	return m
}

func asStringMap(value any) (map[string]any, bool) {
	m, ok := value.(map[string]any)
	return m, ok
}

func asStringSlice(value any) []any {
	s, _ := value.([]any)
	return s
}

func asString(value any) string {
	s, _ := value.(string)
	return s
}

func asBool(value any) bool {
	b, _ := value.(bool)
	return b
}
