package com.example.cil.core;

import com.example.cil.port.SystemRole;
import com.example.cil.port.VendorAdapter;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The connected systems, by role. Adding a system means adding an adapter bean. */
@Component
public class AdapterRegistry {
    private final Map<SystemRole, VendorAdapter> byRole = new EnumMap<>(SystemRole.class);

    public AdapterRegistry(List<VendorAdapter> adapters) {
        for (VendorAdapter adapter : adapters) {
            if (byRole.put(adapter.role(), adapter) != null) {
                throw new IllegalStateException("Two adapters for role " + adapter.role());
            }
        }
    }

    public VendorAdapter get(SystemRole role) {
        VendorAdapter adapter = byRole.get(role);
        if (adapter == null) {
            throw new IllegalStateException("No adapter for role " + role);
        }
        return adapter;
    }

    public List<VendorAdapter> others(SystemRole role) {
        return byRole.values().stream().filter(a -> a.role() != role).toList();
    }
}
