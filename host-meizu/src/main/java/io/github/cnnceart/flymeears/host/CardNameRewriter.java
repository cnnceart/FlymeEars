package io.github.cnnceart.flymeears.host;

/** Pure JSON name expansion for the SystemUI device-center card. */
public final class CardNameRewriter {
    private CardNameRewriter() { }

    public static String withFullName(String json, String full) {
        if (json == null || full == null || full.isEmpty() || json.contains(full)) return json;
        String shortName = full.replaceFirst("(?i)^(OPPO|realme|OnePlus|MEIZU|Meizu)\\s+", "");
        if (shortName.isEmpty() || shortName.equals(full) || !json.contains(shortName)) return json;
        return json.replace(shortName, full);
    }
}

