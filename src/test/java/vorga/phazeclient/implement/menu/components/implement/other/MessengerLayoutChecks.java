package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.messenger.ChatRoster;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class MessengerLayoutChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        MessengerViewComponent view = new MessengerViewComponent();
        MessengerService service = MessengerService.getInstance();
        ChatRoster roster = (ChatRoster) field(MessengerService.class, "roster").get(service);
        List<MessengerService.Friend> originalFriends = roster.friends();
        try {
            List<MessengerService.Friend> rows = new ArrayList<>();
            for (int index = 0; index < 8; index++) {
                rows.add(new MessengerService.Friend("friend" + index, "Friend" + index, index));
            }
            publishFriends(roster, rows);
            friendViewport(view, roster, rows);
            groupViewport();
            settingsViewport(view);
        } finally {
            publishFriends(roster, originalFriends);
            service.stop();
        }
        System.out.println("Messenger layout checks passed: " + checks);
    }

    private static void publishFriends(ChatRoster roster, List<MessengerService.Friend> rows) {
        try (var snapshot = roster.beginRefresh(false)) {
            snapshot.friends(rows);
            snapshot.commit();
        }
    }

    private static void friendViewport(MessengerViewComponent view, ChatRoster roster,
                                       List<MessengerService.Friend> rows) throws Exception {
        Field scroll = field(MessengerViewComponent.class, "friendsScroll");
        Method clamp = method("clampFriendsScroll", int.class, float.class);
        Method hit = method("friendPreviewAt", double.class, double.class,
                float.class, float.class, float.class, float.class);

        scroll.setDouble(view, 1_000.0D);
        check((float) clamp.invoke(view, rows.size(), 58.0F) == 100.0F,
                "scroll stops with the final friend fully visible");
        check(index(hit, view, 5.0D, 11.0D) == 5, "the sixth friend is reachable after scrolling");
        check(index(hit, view, 5.0D, 67.0D) == 7, "the final friend is reachable");
        check(index(hit, view, 5.0D, 29.0D) == -1, "the gap between rows is not clickable");
        check(index(hit, view, 5.0D, 9.0D) == -1, "clipped rows cannot be clicked above the viewport");
        check(index(hit, view, 5.0D, 69.0D) == -1, "clipped rows cannot be clicked below the viewport");
        check(index(hit, view, 101.0D, 11.0D) == -1, "friend hitboxes remain inside the sidebar");

        scroll.setDouble(view, 10.0D);
        check(index(hit, view, 5.0D, 11.0D) == 0, "the visible part of a clipped first row remains clickable");
        scroll.setDouble(view, -100.0D);
        check((float) clamp.invoke(view, rows.size(), 58.0F) == 0.0F, "scroll cannot move before the first row");
        scroll.setDouble(view, 100.0D);
        publishFriends(roster, rows.subList(0, 2));
        check(index(hit, view, 5.0D, 11.0D) == 0 && scroll.getDouble(view) == 0.0D,
                "hit testing clamps stale scroll when the friend list shrinks");
        publishFriends(roster, List.of());
        check(index(hit, view, 5.0D, 11.0D) == -1, "an empty list has no friend hitboxes");
    }

    private static int index(Method hit, MessengerViewComponent view, double x, double y) throws Exception {
        var friend = (MessengerService.Friend) hit.invoke(view, x, y, 0.0F, 10.0F, 100.0F, 68.0F);
        return friend == null ? -1 : Integer.parseInt(friend.id().substring("friend".length()));
    }

    private static void settingsViewport(MessengerViewComponent view) throws Exception {
        Class<?> owner = MessengerViewComponent.class;
        Field scroll = field(owner, "listScroll");
        int count = ((List<?>) field(owner, "settings").get(view)).size();
        float height = field(owner, "DIRECT_CARD_HEIGHT").getFloat(null);
        float step = field(owner, "DIRECT_ROW_STEP").getFloat(null);
        float footer = field(owner, "SETTINGS_FOOTER").getFloat(null);
        float bottom = step + height + footer;
        Method hit = method("settingIndex", double.class, double.class, float.class, float.class, float.class, float.class);
        scroll.setDouble(view, 1_000.0D);
        check((int) hit.invoke(view, 5.0D, step + 1.0D, 0.0F, 0.0F, 100.0F, bottom) == count - 1,
                "a two-card viewport scrolls all the way to the last messenger toggle");
        check((int) hit.invoke(view, 5.0D, height + 1.0D, 0.0F, 0.0F, 100.0F, bottom) == -1
                        && (int) hit.invoke(view, 5.0D, bottom - 1.0D, 0.0F, 0.0F, 100.0F, bottom) == -1,
                "the settings gap and footer cannot toggle a preference");
        check((int) hit.invoke(view, 5.0D, 1.0D, 0.0F, 0.0F, 100.0F, 500.0F) == 0 && scroll.getDouble(view) == 0,
                "resizing the menu restores the first row when all settings fit");
    }

    private static void groupViewport() throws Exception {
        Method bottom = method("groupMembersBottom", float.class, float.class);
        check((float) bottom.invoke(null, 10.0F, 100.0F) == 88.0F,
                "the member viewport contains whole rows and preserves the button gap");
        check((float) bottom.invoke(null, 10.0F, 34.0F) == 28.0F, "one full member row fits exactly");
        check((float) bottom.invoke(null, 10.0F, 25.0F) == 19.0F,
                "a viewport smaller than one row uses only its available space");
        check((float) bottom.invoke(null, 10.0F, 15.0F) == 10.0F,
                "a collapsed viewport never has negative height");
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(String name, Class<?>... types) throws Exception {
        Method method = MessengerViewComponent.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
