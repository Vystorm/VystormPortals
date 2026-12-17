package at.esoren.vystormportals.ui;

import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.trips.PortalTrips;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.dialog.DialogInterface;

class PortalPickerTest {
    private final PortalsPlugin plugin=mock(PortalsPlugin.class);
    private final Player player=mock(Player.class);
    private final DialogInterface dialogs=mock(DialogInterface.class);
    private List<PortalMenu.Choice> rows;
    private PortalMenu menu;

    @BeforeEach void setup() throws Exception {
        API core=mock(API.class);
        when(plugin.core()).thenReturn(core);
        when(core.dialogs()).thenReturn(dialogs);
        when(player.locale()).thenReturn(Locale.US);
        when(plugin.openChoices(eq(player),anyString(),anyList(),anyInt(),any())).thenAnswer(call->{
            rows=call.getArgument(2);
            return true;
        });
        menu=new PortalMenu(plugin,PortalPanelTest.lang());
    }

    private void choose(String label) {
        rows.stream().filter(row->row.label().equals(label)).findFirst().orElseThrow().action().run();
    }

    @SuppressWarnings("unchecked")
    private void submit(String name) {
        ArgumentCaptor<Consumer<String>> answer=ArgumentCaptor.forClass(Consumer.class);
        verify(dialogs).prompt(any(),eq(player),anyString(),anyString(),anyString(),answer.capture(),any(),any());
        answer.getValue().accept(name);
    }

    @Test void uprightSelectorsDefaultToThreeAndSendBothChosenDimensions() {
        menu.create(player);
        choose("Width · 3");
        assertEquals(List.of("2","3","4","5","6","7","8"),rows.stream().map(PortalMenu.Choice::label).toList());
        choose("8");
        choose("Height · 3");
        choose("2");
        rows.getLast().action().run();
        submit("wide gate");
        verify(plugin).run(player,"create","wide-gate","8","2");
    }

    @Test void offlineTrustedPlayerCanBeRevokedByStableId() {
        UUID friend=UUID.randomUUID();
        var portal=PortalPanelTest.portal("mine",UUID.randomUUID()).trust(friend);
        when(plugin.portals()).thenReturn(java.util.Map.of("mine",portal));
        when(plugin.canEdit(player,portal)).thenReturn(true);
        when(plugin.trust()).thenReturn(new PortalsPlugin.Trust(true,16,true));
        when(plugin.playerName(friend)).thenReturn("Alex");
        menu.trusted(player,"mine",0);
        choose("Revoke access for Alex");
        verify(plugin).run(player,"untrust","mine",friend.toString());
    }

    @Test void orderedStopPickerSavesThroughTripCommand() {
        var trips=mock(PortalTrips.class);
        when(plugin.trips()).thenReturn(trips);
        when(plugin.tripsAvailable(player)).thenReturn(true);
        when(trips.suggest(eq(player),any())).thenReturn(List.of("a","b","c"));
        menu.trips(player);
        choose("New trip");
        choose("b");
        assertFalse(rows.stream().anyMatch(c->c.label().equals("Save route") || c.label().equals("b")));
        choose("a");
        choose("Save route");
        submit("tour");
        verify(trips).command(player,"save tour b a");
    }
}
