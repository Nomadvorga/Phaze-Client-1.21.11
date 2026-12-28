package vorga.phazeclient.base.util;

import vorga.phazeclient.implement.messenger.MessengerSession;

import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Resolve client services lazily. Headless messengers supply their own ports. */
record MessengerPlatform(MessengerSession.Transport transport, Supplier<MessengerSession.Account> account,
                         Consumer<Iterable<String>> preload, IntSupplier onlineCount) {
    static MessengerPlatform client() {
        return new MessengerPlatform(new MessengerHttp(() -> RemoteRulesService.getInstance().getApiBase(), 40_000),
                MessengerAccount::current, names -> SkinAvatarService.getInstance().preload(names),
                () -> RemoteRulesService.getInstance().getOnlineCount());
    }
}
