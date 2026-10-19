package com.ikonex.ibs_api.bulkalerts.core.delivery;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Finds the sender for a channel + provider among all ChannelSender beans. */
@Component
public class SenderRegistry {

    private final List<ChannelSender> senders;

    public SenderRegistry(List<ChannelSender> senders) {
        this.senders = List.copyOf(senders);
    }

    public Optional<ChannelSender> find(AlertChannel channel, String provider) {
        if (channel == AlertChannel.REALTIME) {
            return senders.stream().filter(s -> s.channel() == AlertChannel.REALTIME).findFirst();
        }
        String wanted = provider == null ? "" : provider.toUpperCase(Locale.ROOT);
        return senders.stream()
                .filter(s -> s.channel() == channel && s.provider().equalsIgnoreCase(wanted))
                .findFirst();
    }

    /** Provider codes available for a channel, e.g. [AFRICASTALKING]. */
    public List<String> providers(AlertChannel channel) {
        return senders.stream().filter(s -> s.channel() == channel).map(ChannelSender::provider).toList();
    }
}
