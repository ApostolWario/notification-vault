package com.zygisk_enc.notivault.shared;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java JSON payload DTOs exchanged inside AES-256-GCM envelopes between Client and Server.
 */
public final class VaultPayloads {

    private VaultPayloads() {}

    public static final class NotificationEvent {
        public final String eventId;
        public final String deviceId;
        public final String deviceName;
        public final String packageName;
        public final String appName;
        public final String title;
        public final String text;
        public final String bigText;
        public final long timestamp;
        public final int userId;
        public final String metadataJson;
        public final List<String> imagesBase64;
        public final String iconStamp;

        public NotificationEvent(String eventId,
                                 String deviceId,
                                 String deviceName,
                                 String packageName,
                                 String appName,
                                 String title,
                                 String text,
                                 String bigText,
                                 long timestamp,
                                 int userId,
                                 String metadataJson,
                                 List<String> imagesBase64,
                                 String iconStamp) {
            this.eventId = nonNull(eventId);
            this.deviceId = nonNull(deviceId);
            this.deviceName = nonNull(deviceName);
            this.packageName = nonNull(packageName);
            this.appName = nonNull(appName);
            this.title = nonNull(title);
            this.text = nonNull(text);
            this.bigText = bigText;
            this.timestamp = timestamp;
            this.userId = userId;
            this.metadataJson = metadataJson;
            this.imagesBase64 = imagesBase64 != null
                    ? Collections.unmodifiableList(new ArrayList<>(imagesBase64))
                    : Collections.emptyList();
            this.iconStamp = nonNull(iconStamp);
        }

        public String toJsonString() {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("eventId", eventId);
            o.put("deviceId", deviceId);
            o.put("deviceName", deviceName);
            o.put("packageName", packageName);
            o.put("appName", appName);
            o.put("title", title);
            o.put("text", text);
            if (bigText != null) o.put("bigText", bigText);
            o.put("timestamp", timestamp);
            o.put("userId", userId);
            if (metadataJson != null) o.put("metadataJson", metadataJson);
            if (!imagesBase64.isEmpty()) {
                List<String> filtered = new ArrayList<>();
                for (String img : imagesBase64) {
                    if (img != null && !img.isEmpty()) filtered.add(img);
                }
                o.put("imagesBase64", filtered);
            }
            if (!iconStamp.isEmpty()) o.put("iconStamp", iconStamp);
            return SimpleJson.stringify(o);
        }

        public static NotificationEvent fromJsonString(String json) {
            Map<String, Object> o = SimpleJson.parseObject(json);
            List<String> images = new ArrayList<>();
            List<Object> arr = SimpleJson.getList(o, "imagesBase64");
            if (arr != null) {
                for (Object item : arr) {
                    if (item != null) {
                        String s = String.valueOf(item);
                        if (!s.isEmpty()) images.add(s);
                    }
                }
            }
            return new NotificationEvent(
                    SimpleJson.getString(o, "eventId", ""),
                    SimpleJson.getString(o, "deviceId", ""),
                    SimpleJson.getString(o, "deviceName", ""),
                    SimpleJson.getString(o, "packageName", ""),
                    SimpleJson.getString(o, "appName", ""),
                    SimpleJson.getString(o, "title", ""),
                    SimpleJson.getString(o, "text", ""),
                    SimpleJson.getNullableString(o, "bigText"),
                    SimpleJson.getLong(o, "timestamp", System.currentTimeMillis()),
                    SimpleJson.getInt(o, "userId", 0),
                    SimpleJson.getNullableString(o, "metadataJson"),
                    images,
                    SimpleJson.getString(o, "iconStamp", "")
            );
        }
    }

    public static final class ToastEvent {
        public final String eventId;
        public final String deviceId;
        public final String deviceName;
        public final String packageName;
        public final String appName;
        public final String text;
        public final long timestamp;
        public final int userId;

        public ToastEvent(String eventId,
                          String deviceId,
                          String deviceName,
                          String packageName,
                          String appName,
                          String text,
                          long timestamp,
                          int userId) {
            this.eventId = nonNull(eventId);
            this.deviceId = nonNull(deviceId);
            this.deviceName = nonNull(deviceName);
            this.packageName = nonNull(packageName);
            this.appName = nonNull(appName);
            this.text = nonNull(text);
            this.timestamp = timestamp;
            this.userId = userId;
        }

        public String toJsonString() {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("eventId", eventId);
            o.put("deviceId", deviceId);
            o.put("deviceName", deviceName);
            o.put("packageName", packageName);
            o.put("appName", appName);
            o.put("text", text);
            o.put("timestamp", timestamp);
            o.put("userId", userId);
            return SimpleJson.stringify(o);
        }

        public static ToastEvent fromJsonString(String json) {
            Map<String, Object> o = SimpleJson.parseObject(json);
            return new ToastEvent(
                    SimpleJson.getString(o, "eventId", ""),
                    SimpleJson.getString(o, "deviceId", ""),
                    SimpleJson.getString(o, "deviceName", ""),
                    SimpleJson.getString(o, "packageName", ""),
                    SimpleJson.getString(o, "appName", ""),
                    SimpleJson.getString(o, "text", ""),
                    SimpleJson.getLong(o, "timestamp", System.currentTimeMillis()),
                    SimpleJson.getInt(o, "userId", 0)
            );
        }
    }

    public static final class IconCheckRequest {
        public final String packageName;
        public final int userId;
        public final String iconStamp;

        public IconCheckRequest(String packageName, int userId, String iconStamp) {
            this.packageName = nonNull(packageName);
            this.userId = userId;
            this.iconStamp = nonNull(iconStamp);
        }

        public String toJsonString() {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("packageName", packageName);
            o.put("userId", userId);
            o.put("iconStamp", iconStamp);
            return SimpleJson.stringify(o);
        }

        public static IconCheckRequest fromJsonString(String json) {
            Map<String, Object> o = SimpleJson.parseObject(json);
            return new IconCheckRequest(
                    SimpleJson.getString(o, "packageName", ""),
                    SimpleJson.getInt(o, "userId", 0),
                    SimpleJson.getString(o, "iconStamp", "")
            );
        }
    }

    public static final class IconUploadRequest {
        public final String packageName;
        public final int userId;
        public final String iconStamp;
        public final String webpBase64;

        public IconUploadRequest(String packageName, int userId, String iconStamp, String webpBase64) {
            this.packageName = nonNull(packageName);
            this.userId = userId;
            this.iconStamp = nonNull(iconStamp);
            this.webpBase64 = nonNull(webpBase64);
        }

        public String toJsonString() {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("packageName", packageName);
            o.put("userId", userId);
            o.put("iconStamp", iconStamp);
            o.put("webpBase64", webpBase64);
            return SimpleJson.stringify(o);
        }

        public static IconUploadRequest fromJsonString(String json) {
            Map<String, Object> o = SimpleJson.parseObject(json);
            return new IconUploadRequest(
                    SimpleJson.getString(o, "packageName", ""),
                    SimpleJson.getInt(o, "userId", 0),
                    SimpleJson.getString(o, "iconStamp", ""),
                    SimpleJson.getString(o, "webpBase64", "")
            );
        }
    }

    public static final class CatalogAppItem {
        public final String packageName;
        public final String appName;
        public final boolean isSystem;
        public final boolean isWorkProfile;
        public final int userId;
        public final String iconStamp;

        public CatalogAppItem(String packageName,
                              String appName,
                              boolean isSystem,
                              boolean isWorkProfile,
                              int userId,
                              String iconStamp) {
            this.packageName = nonNull(packageName);
            this.appName = nonNull(appName);
            this.isSystem = isSystem;
            this.isWorkProfile = isWorkProfile;
            this.userId = userId;
            this.iconStamp = nonNull(iconStamp);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("pkg", packageName);
            o.put("name", appName);
            o.put("sys", isSystem);
            o.put("work", isWorkProfile);
            o.put("uid", userId);
            o.put("stamp", iconStamp);
            return o;
        }

        public static CatalogAppItem fromMap(Map<String, Object> o) {
            return new CatalogAppItem(
                    SimpleJson.getString(o, "pkg", ""),
                    SimpleJson.getString(o, "name", ""),
                    SimpleJson.getBoolean(o, "sys", false),
                    SimpleJson.getBoolean(o, "work", false),
                    SimpleJson.getInt(o, "uid", 0),
                    SimpleJson.getString(o, "stamp", "")
            );
        }
    }

    public static final class AppCatalogSync {
        public final String deviceId;
        public final String deviceName;
        public final List<CatalogAppItem> apps;

        public AppCatalogSync(String deviceId, String deviceName, List<CatalogAppItem> apps) {
            this.deviceId = nonNull(deviceId);
            this.deviceName = nonNull(deviceName);
            this.apps = apps != null
                    ? Collections.unmodifiableList(new ArrayList<>(apps))
                    : Collections.emptyList();
        }

        public String toJsonString() {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("deviceId", deviceId);
            o.put("deviceName", deviceName);
            List<Object> arr = new ArrayList<>(apps.size());
            for (CatalogAppItem item : apps) {
                arr.add(item.toMap());
            }
            o.put("apps", arr);
            return SimpleJson.stringify(o);
        }

        @SuppressWarnings("unchecked")
        public static AppCatalogSync fromJsonString(String json) {
            Map<String, Object> o = SimpleJson.parseObject(json);
            List<CatalogAppItem> list = new ArrayList<>();
            List<Object> arr = SimpleJson.getList(o, "apps");
            if (arr != null) {
                for (Object item : arr) {
                    if (item instanceof Map) {
                        CatalogAppItem parsed = CatalogAppItem.fromMap((Map<String, Object>) item);
                        if (!parsed.packageName.isEmpty()) {
                            list.add(parsed);
                        }
                    }
                }
            }
            return new AppCatalogSync(
                    SimpleJson.getString(o, "deviceId", ""),
                    SimpleJson.getString(o, "deviceName", ""),
                    list
            );
        }
    }

    public static String buildHealthResponseJson(String serverId, String serverName, boolean acceptingEvents) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("ok", true);
        o.put("serverId", nonNull(serverId));
        o.put("serverName", nonNull(serverName));
        o.put("protocolVersion", VaultProtocol.PROTOCOL_VERSION);
        o.put("serverTimeMs", System.currentTimeMillis());
        o.put("acceptingEvents", acceptingEvents);
        return SimpleJson.stringify(o);
    }

    public static String buildAckResponseJson(String eventId, boolean accepted, boolean deduplicated, boolean filtered) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("eventId", nonNull(eventId));
        o.put("accepted", accepted);
        o.put("deduplicated", deduplicated);
        o.put("filtered", filtered);
        return SimpleJson.stringify(o);
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
