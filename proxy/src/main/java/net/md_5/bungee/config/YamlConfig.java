package net.md_5.bungee.config;

import net.md_5.bungee.Util;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ConfigurationAdapter;
import net.md_5.bungee.api.config.ListenerInfo;
import net.md_5.bungee.api.config.ServerInfo;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;

public class YamlConfig implements ConfigurationAdapter {

    private Yaml yaml;
    private Map config;
    private final File file = new File("config.yml");

    @Override
    public void load() {
        try {
            file.createNewFile();
            DumperOptions options = new DumperOptions();
            options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            yaml = new Yaml(options);

            try (InputStream is = new FileInputStream(file)) {
                config = yaml.load(is);
            }

            if (config == null) {
                config = new LinkedHashMap();
            } else {
                config = new LinkedHashMap(config);
            }
        } catch (IOException ex) {
            throw new RuntimeException("Could not load configuration!", ex);
        }

        Map<String, Object> permissions = get("permissions", new HashMap<String, Object>());
        if (permissions.isEmpty()) {
            permissions.put("default", Arrays.asList(new String[]
                    {
                            "bungeecord.command.server", "bungeecord.command.list"
                    }));
            permissions.put("admin", Arrays.asList(new String[]
                    {
                            "bungeecord.command.alert", "bungeecord.command.end", "bungeecord.command.ip", "bungeecord.command.reload"
                    }));
        }

        Map<String, Object> groups = get("groups", new HashMap<String, Object>());
        if (groups.isEmpty()) {
            groups.put("md_5", Collections.singletonList("admin"));
        }
    }

    private <T> T get(String path, T def) {
        return get(path, def, config);
    }

    @SuppressWarnings("unchecked")
    private <T> T get(String path, T def, Map submap) {
        int index = path.indexOf('.');
        if (index == -1) {
            Object val = submap.get(path);
            if (val == null && def != null) {
                val = def;
                submap.put(path, def);
                save();
            }
            return (T) val;
        } else {
            String first = path.substring(0, index);
            String second = path.substring(index + 1, path.length());
            Map sub = (Map) submap.get(first);
            if (sub == null) {
                sub = new LinkedHashMap();
                submap.put(first, sub);
            }
            return get(second, def, sub);
        }
    }

    @SuppressWarnings("unchecked")
    private void set(String path, Object val, Map submap) {
        int index = path.indexOf('.');
        if (index == -1) {
            if (val == null) {
                submap.remove(path);
            } else {
                submap.put(path, val);
            }
            save();
        } else {
            String first = path.substring(0, index);
            String second = path.substring(index + 1, path.length());
            Map sub = (Map) submap.get(first);
            if (sub == null) {
                sub = new LinkedHashMap();
                submap.put(first, sub);
            }
            set(second, val, sub);
        }
    }

    private void save() {
        try {
            try (FileWriter wr = new FileWriter(file)) {
                yaml.dump(config, wr);
            }
        } catch (IOException ex) {
            ProxyServer.getInstance().getLogger().log(Level.WARNING, "Could not save config", ex);
        }
    }

    @Override
    public int getInt(String path, int def) {
        return get(path, def);
    }

    @Override
    public String getString(String path, String def) {
        return get(path, def);
    }

    @Override
    public boolean getBoolean(String path, boolean def) {
        return get(path, def);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, ServerInfo> getServers() {
        Map<String, Map<String, Object>> base = get("servers", (Map) Collections.singletonMap("lobby", new LinkedHashMap<>()));
        Map<String, ServerInfo> ret = new LinkedHashMap<>();

        for (Map.Entry<String, Map<String, Object>> entry : base.entrySet()) {
            Map<String, Object> val = entry.getValue();
            String name = entry.getKey();
            String addr = get("address", "localhost:25565", val);
            String motd = ChatColor.translateAlternateColorCodes('&', get("motd", "&1Just another BungeeCord - Forced Host", val));
            boolean restricted = get("restricted", false, val);
            String secret = get("secret", "none", val);
            InetSocketAddress address = Util.getAddr(addr);
            ServerInfo info = ProxyServer.getInstance().constructServerInfo(name, address, motd, restricted, Objects.equals(secret, "none") ? null : secret);
            ret.put(name, info);
        }

        return ret;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Collection<ListenerInfo> getListeners() {
        Collection<Map<String, Object>> base = get("listeners", (Collection) Arrays.asList(new Map[]
                {
                        new LinkedHashMap()
                }));
        Collection<ListenerInfo> ret = new LinkedHashSet<>();

        for (Map<String, Object> val : base) {
            String motd = get("motd", "&1Another Bungee server", val);
            motd = ChatColor.translateAlternateColorCodes('&', motd);

            int maxPlayers = get("max_players", 1, val);
            int maxSampleSize = get("max_sample_size", 0, val);
            boolean forceDefault = get("force_default_server", false, val);
            String host = get("host", "0.0.0.0:25577", val);
            InetSocketAddress address = Util.getAddr(host);
            boolean setLocalAddress = get("bind_local_address", true, val);
            boolean proxyProtocol = get("proxy_protocol", false, val);
            List<String> serverPriority = new ArrayList<>(get("priorities", Collections.EMPTY_LIST, val));

            // Default server list migration
            String defaultServer = get("default_server", null, val);
            String fallbackServer = get("fallback_server", null, val);
            if (defaultServer != null) {
                serverPriority.add(defaultServer);
                set("default_server", null, val);
            }
            if (fallbackServer != null) {
                serverPriority.add(fallbackServer);
                set("fallback_server", null, val);
            }

            // Add defaults if required
            if (serverPriority.isEmpty()) {
                serverPriority.add("lobby");
            }
            set("priorities", serverPriority, val);

            ListenerInfo info = new ListenerInfo(address, motd, maxPlayers, maxSampleSize, serverPriority, forceDefault, setLocalAddress, proxyProtocol);
            ret.add(info);
        }

        return ret;
    }

    @Override
    public Collection<String> getGroups(String player) {
        Map<String, Collection<String>> raw = get("groups", Collections.emptyMap());
        Collection<String> groups = raw.get(player);

        Collection<String> ret = (groups == null) ? new LinkedHashSet<>() : new LinkedHashSet<>(groups);
        ret.add("default");
        return ret;
    }

    @Override
    public Collection<?> getList(String path, Collection<?> def) {
        return get(path, def);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Collection<String> getPermissions(String group) {
        return get("permissions." + group, Collections.EMPTY_LIST);
    }
}
