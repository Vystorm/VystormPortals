package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.travel.TravelGates;

import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import Vystorm.vystorm_core.API;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Core hub for tests without a server. Every manager is the interface's own default: its parts delegate to Core's
 * static code exactly as the plugin's direct calls did before, so static mocks of Core classes keep working. Internal, not API. */
public final class TestCore {
    private TestCore() {}

    /** Internal, not API. */
    public static PortalsPlugin mode(org.mockito.stubbing.Answer<?> defaults) {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        return mock(PortalsPlugin.class, org.mockito.Mockito.withSettings().useConstructor(owner).defaultAnswer(defaults));
    }

    // CALLS_REAL_METHODS bypasses the constructor and its field initializers.
    /** Internal, not API. */
    public static TravelGates gates() throws ReflectiveOperationException {
        TravelGates gates = mock(TravelGates.class, CALLS_REAL_METHODS);
        for (String name : java.util.List.of("destinations", "windows")) {
            var field = TravelGates.class.getDeclaredField(name);
            field.setAccessible(true);
            var constructor = field.getType().getDeclaredConstructor(TravelGates.class);
            constructor.setAccessible(true);
            field.set(gates, constructor.newInstance(gates));
        }
        return gates;
    }

    /** Internal, not API. */
    public static API api() {
        Map<Method, Object> managers = new ConcurrentHashMap<>();
        return mock(API.class, invocation -> {
            Class<?> type = invocation.getMethod().getReturnType();
            if (!type.isInterface()) return RETURNS_DEFAULTS.answer(invocation);
            return managers.computeIfAbsent(invocation.getMethod(), method -> mock(type, CALLS_REAL_METHODS));
        });
    }
}
