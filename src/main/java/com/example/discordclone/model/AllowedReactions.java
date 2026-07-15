package com.example.discordclone.model;

import java.util.Set;

public class AllowedReactions {
    // сердце, огонь, огненное сердце и несколько других распространённых реакций
    public static final Set<String> EMOJIS = Set.of(
            "❤️", "🔥", "❤️‍🔥", "👍", "👎", "😂", "😮", "😢", "👏", "🎉"
    );

    public static boolean isAllowed(String emoji) {
        return emoji != null && EMOJIS.contains(emoji);
    }
}
