package net.md_5.bungee.config;

import com.google.common.base.Preconditions;
import com.legacyminecraft.bungeeposeidon.profile.ProfileLookupMethod;
import com.legacyminecraft.bungeeposeidon.profile.WrongNameCasingHandlingMode;
import lombok.Getter;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ConfigurationAdapter;
import net.md_5.bungee.api.config.ListenerInfo;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.util.CaseInsensitiveMap;
import net.md_5.bungee.util.CaseInsensitiveSet;

import java.util.Arrays;
import java.util.Collection;
import java.util.Map;

/**
 * Core configuration for the proxy.
 */
@Getter
public class BungeeConfiguration {

    /**
     * Time before users are disconnected due to no network activity.
     */
    private int timeout = 30000;
    /**
     * Set of all listeners.
     */
    private Collection<ListenerInfo> listeners;
    /**
     * Set of all servers.
     */
    private Map<String, ServerInfo> servers;
    /**
     * Should we check minecraft.net auth.
     */
    private boolean onlineMode = true;
    private int playerLimit = -1;
    private Collection<String> disabledCommands;
    private int serverConnectTimeout = 5000;
    private int throttle = 4000;

    private ProfileLookupMethod profileLookupMethod = ProfileLookupMethod.GET;
    private String profileLookupByNameUrl = "https://api.minecraftservices.com/minecraft/profile/lookup/name/{name}";
    private String profileLookupByIdUrl = "https://api.minecraftservices.com/minecraft/profile/lookup/{uuid}";
    private String profileLookupBulkByNameUrl = "https://api.minecraftservices.com/minecraft/profile/lookup/bulk/byname";
    private boolean allowOfflineAccounts = true;
    private boolean prefixOfflineUsernames = false;
    private boolean useLegacyUuidGeneration = false;
    private WrongNameCasingHandlingMode handleWrongNameCasing = WrongNameCasingHandlingMode.KEEP;
    private boolean hybridAuth = true;
    private boolean kickOnInvalidHybridSession = true;

    public void load() {
        ConfigurationAdapter adapter = ProxyServer.getInstance().getConfigurationAdapter();
        adapter.load();

        listeners = adapter.getListeners();
        timeout = adapter.getInt("timeout", timeout);
        onlineMode = adapter.getBoolean("online_mode", onlineMode);
        playerLimit = adapter.getInt("player_limit", playerLimit);
        serverConnectTimeout = adapter.getInt("server_connect_timeout", serverConnectTimeout);
        throttle = adapter.getInt("connection_throttle", throttle);

        disabledCommands = new CaseInsensitiveSet((Collection<String>) adapter.getList("disabled_commands", Arrays.asList("find")));

        profileLookupMethod = ProfileLookupMethod.valueOf(adapter.getString("profile_lookup_method", profileLookupMethod.name()));
        profileLookupByNameUrl = adapter.getString("profile_lookup_by_name_url", profileLookupByNameUrl);
        profileLookupByIdUrl = adapter.getString("profile_lookup_by_id_url", profileLookupByIdUrl);
        profileLookupBulkByNameUrl = adapter.getString("profile_lookup_bulk_by_name_url", profileLookupBulkByNameUrl);
        allowOfflineAccounts = adapter.getBoolean("allow_offline_accounts", allowOfflineAccounts);
        prefixOfflineUsernames = adapter.getBoolean("prefix_offline_usernames", prefixOfflineUsernames);
        useLegacyUuidGeneration = adapter.getBoolean("use_legacy_uuid_generation", useLegacyUuidGeneration);
        handleWrongNameCasing = WrongNameCasingHandlingMode.valueOf(adapter.getString("handle_wrong_name_casing", handleWrongNameCasing.name()));
        hybridAuth = adapter.getBoolean("hybrid_auth", hybridAuth);
        kickOnInvalidHybridSession = adapter.getBoolean("kick_on_invalid_hybrid_session", kickOnInvalidHybridSession);

        Preconditions.checkArgument(listeners != null && !listeners.isEmpty(), "No listeners defined.");

        Map<String, ServerInfo> newServers = adapter.getServers();
        Preconditions.checkArgument(newServers != null && !newServers.isEmpty(), "No servers defined");

        if (servers == null) {
            servers = new CaseInsensitiveMap<>(newServers);
        } else {
            for (ServerInfo oldServer : servers.values()) {
                // Don't allow servers to be removed
                Preconditions.checkArgument(newServers.containsValue(oldServer), "Server %s removed on reload!", oldServer.getName());
            }

            // Add new servers
            for (Map.Entry<String, ServerInfo> newServer : newServers.entrySet()) {
                if (!servers.containsValue(newServer.getValue())) {
                    servers.put(newServer.getKey(), newServer.getValue());
                }
            }
        }

        for (ListenerInfo listener : listeners) {
            for (int i = 0; i < listener.getServerPriority().size(); i++) {
                String server = listener.getServerPriority().get(i);
                Preconditions.checkArgument(servers.containsKey(server), "Server %s (priority %s) is not defined", server, i);
            }
        }
    }
}
