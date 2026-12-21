package com.zygisk_enc.notivault.util;

import android.app.Notification;
import android.content.Context;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public final class MetadataHelper {

    private MetadataHelper() {}

    /**
     * Extracts all extended Android system metadata from StatusBarNotification into a structured JSON string.
     */
    @Nullable
    public static String extractJson(@NonNull StatusBarNotification sbn, @NonNull Notification notification, @NonNull Context context) {
        try {
            JSONObject obj = new JSONObject();

            obj.put("notificationId", sbn.getId());
            if (sbn.getTag() != null) obj.put("tag", sbn.getTag());
            if (sbn.getKey() != null) obj.put("key", sbn.getKey());
            if (sbn.getGroupKey() != null) obj.put("groupKey", sbn.getGroupKey());
            if (sbn.getOverrideGroupKey() != null) obj.put("overrideGroupKey", sbn.getOverrideGroupKey());
            obj.put("postTime", sbn.getPostTime());
            obj.put("isClearable", sbn.isClearable());
            obj.put("isOngoing", sbn.isOngoing());

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (notification.getChannelId() != null) {
                    obj.put("channelId", notification.getChannelId());
                }
                if (notification.getShortcutId() != null) {
                    obj.put("shortcutId", notification.getShortcutId());
                }
            }

            if (notification.category != null) {
                obj.put("category", notification.category);
            }

            obj.put("priority", parsePriority(notification.priority));
            obj.put("priorityRaw", notification.priority);
            obj.put("flagsRaw", notification.flags);

            List<String> flagNames = parseFlags(notification.flags);
            JSONArray flagsArray = new JSONArray();
            for (String f : flagNames) {
                flagsArray.put(f);
            }
            obj.put("flags", flagsArray);

            obj.put("visibility", parseVisibility(notification.visibility));
            if (notification.number > 0) {
                obj.put("badgeNumber", notification.number);
            }

            if (notification.actions != null) {
                obj.put("actionsCount", notification.actions.length);
                JSONArray actionsArray = new JSONArray();
                for (Notification.Action action : notification.actions) {
                    if (action != null && action.title != null) {
                        actionsArray.put(action.title.toString());
                    }
                }
                obj.put("actionTitles", actionsArray);
            } else {
                obj.put("actionsCount", 0);
            }

            return obj.toString();
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    /**
     * Builds a lightweight metadata snapshot directly from Android notification
     * objects for real-time capture rule evaluation without requiring JSON encoding.
     */
    @NonNull
    public static AppRuleDecision.RuleMetadata extractForRule(
            @NonNull StatusBarNotification sbn,
            @NonNull Notification notification,
            int userId) {
        List<String> flagNames = parseFlags(notification.flags);
        List<String> actionTitles = new ArrayList<>();
        int actionsCount = 0;
        if (notification.actions != null) {
            actionsCount = notification.actions.length;
            for (Notification.Action action : notification.actions) {
                if (action != null && action.title != null) {
                    actionTitles.add(action.title.toString());
                }
            }
        }

        return AppRuleDecision.RuleMetadata.builder()
                .channelId(notification.getChannelId())
                .category(notification.category)
                .priority(parsePriority(notification.priority))
                .priorityRaw(notification.priority)
                .visibility(parseVisibility(notification.visibility))
                .flags(flagNames)
                .isOngoing(sbn.isOngoing() || (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0)
                .isClearable(sbn.isClearable())
                .isGroupSummary((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0)
                .tag(sbn.getTag())
                .shortcutId(notification.getShortcutId())
                .groupKey(sbn.getGroupKey())
                .key(sbn.getKey())
                .notificationId(sbn.getId())
                .actionsCount(actionsCount)
                .actionTitles(actionTitles)
                .userId(userId)
                .build();
    }

    /**
     * Reconstructs a {@link AppRuleDecision.RuleMetadata} snapshot from a serialized
     * metadata JSON string received from a remote client device.
     */
    @NonNull
    public static AppRuleDecision.RuleMetadata parseForRule(@Nullable String metadataJson, int userId) {
        AppRuleDecision.RuleMetadata.Builder builder = AppRuleDecision.RuleMetadata.builder().userId(userId);
        if (metadataJson == null || metadataJson.trim().isEmpty()) {
            return builder.build();
        }
        try {
            JSONObject obj = new JSONObject(metadataJson);
            if (obj.has("channelId")) builder.channelId(obj.optString("channelId", null));
            if (obj.has("category")) builder.category(obj.optString("category", null));
            if (obj.has("priority")) builder.priority(obj.optString("priority", null));
            if (obj.has("priorityRaw")) builder.priorityRaw(obj.optInt("priorityRaw"));
            if (obj.has("visibility")) builder.visibility(obj.optString("visibility", null));
            if (obj.has("isOngoing")) builder.isOngoing(obj.optBoolean("isOngoing"));
            if (obj.has("isClearable")) builder.isClearable(obj.optBoolean("isClearable"));
            if (obj.has("tag")) builder.tag(obj.optString("tag", null));
            if (obj.has("shortcutId")) builder.shortcutId(obj.optString("shortcutId", null));
            if (obj.has("groupKey")) builder.groupKey(obj.optString("groupKey", null));
            if (obj.has("key")) builder.key(obj.optString("key", null));
            if (obj.has("notificationId")) builder.notificationId(obj.optInt("notificationId"));
            if (obj.has("actionsCount")) builder.actionsCount(obj.optInt("actionsCount"));

            JSONArray flagsArr = obj.optJSONArray("flags");
            if (flagsArr != null) {
                List<String> flags = new ArrayList<>(flagsArr.length());
                boolean isGroupSummary = false;
                for (int i = 0; i < flagsArr.length(); i++) {
                    String f = flagsArr.optString(i, "");
                    if (!f.isEmpty()) {
                        flags.add(f);
                        if ("FLAG_GROUP_SUMMARY".equals(f)) {
                            isGroupSummary = true;
                        }
                    }
                }
                builder.flags(flags);
                builder.isGroupSummary(isGroupSummary);
            }

            JSONArray actionsArr = obj.optJSONArray("actionTitles");
            if (actionsArr != null) {
                List<String> actions = new ArrayList<>(actionsArr.length());
                for (int i = 0; i < actionsArr.length(); i++) {
                    String a = actionsArr.optString(i, "");
                    if (!a.isEmpty()) actions.add(a);
                }
                builder.actionTitles(actions);
            }
        } catch (Exception ignored) {
        }
        return builder.build();
    }

    private static String parsePriority(int priority) {
        switch (priority) {
            case Notification.PRIORITY_MAX: return "Max (+2)";
            case Notification.PRIORITY_HIGH: return "High (+1)";
            case Notification.PRIORITY_DEFAULT: return "Default (0)";
            case Notification.PRIORITY_LOW: return "Low (-1)";
            case Notification.PRIORITY_MIN: return "Min (-2)";
            default: return String.valueOf(priority);
        }
    }

    private static String parseVisibility(int visibility) {
        switch (visibility) {
            case Notification.VISIBILITY_PUBLIC: return "Public";
            case Notification.VISIBILITY_PRIVATE: return "Private";
            case Notification.VISIBILITY_SECRET: return "Secret";
            default: return "Default";
        }
    }

    private static List<String> parseFlags(int flags) {
        List<String> list = new ArrayList<>();
        if ((flags & Notification.FLAG_ONGOING_EVENT) != 0) list.add("FLAG_ONGOING_EVENT");
        if ((flags & Notification.FLAG_AUTO_CANCEL) != 0) list.add("FLAG_AUTO_CANCEL");
        if ((flags & Notification.FLAG_NO_CLEAR) != 0) list.add("FLAG_NO_CLEAR");
        if ((flags & Notification.FLAG_GROUP_SUMMARY) != 0) list.add("FLAG_GROUP_SUMMARY");
        if ((flags & Notification.FLAG_INSISTENT) != 0) list.add("FLAG_INSISTENT");
        if ((flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0) list.add("FLAG_ONLY_ALERT_ONCE");
        if ((flags & Notification.FLAG_LOCAL_ONLY) != 0) list.add("FLAG_LOCAL_ONLY");
        if ((flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) list.add("FLAG_FOREGROUND_SERVICE");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if ((flags & Notification.FLAG_BUBBLE) != 0) list.add("FLAG_BUBBLE");
        }
        return list;
    }
}
