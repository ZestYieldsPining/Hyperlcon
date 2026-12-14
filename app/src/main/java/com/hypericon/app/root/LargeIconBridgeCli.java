package com.hypericon.app.root;

import android.content.AttributionSource;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Map;

/**
 * Root-invoked (`app_process`) CLI bridge that invokes `com.miui.home`'s internal MAML and
 * BigIcon size-conversion ContentProviders with a full Android `Bundle` (including
 * `ArrayList<String>` for `relativePackageList`, which `/system/bin/content` cannot pass).
 */
public final class LargeIconBridgeCli {

    private static final String AUTHORITY_ICON_SIZE = "com.miui.home.launcher.bigicon.iconsize";
    private static final String AUTHORITY_MAML = "com.miui.home.maml_provider";

    private LargeIconBridgeCli() {
    }

    public static void main(String[] args) {
        if (args == null || args.length < 3) {
            System.err.println("Usage: apply <mode> <packageName> <spanCode> <productId> | restore <mode> <packageName>");
            System.exit(2);
            return;
        }

        try {
            Looper.prepareMainLooper();
            Object am = Class.forName("android.app.ActivityManager")
                    .getMethod("getService")
                    .invoke(null);
            IBinder token = new Binder();
            AttributionSource attr = new AttributionSource.Builder(0)
                    .setPackageName("root")
                    .build();

            String command = args[0];
            String mode = args[1];
            String packageName = args[2];

            ArrayList<String> relativeList = new ArrayList<>(1);
            relativeList.add(packageName);

            Bundle bundle = new Bundle();
            bundle.putString("packageName", packageName);
            bundle.putBoolean("isDualApp", false);
            bundle.putString("mode", mode);
            bundle.putString("source", "hypericon");
            bundle.putStringArrayList("relativePackageList", relativeList);

            if ("apply".equals(command)) {
                String spanCode = args.length > 3 ? args[3] : "2x1";
                String productId = args.length > 4 ? args[4] : "hypericon";
                bundle.putString("iconSize", spanCode);
                bundle.putBoolean("isDefault", false);
                bundle.putString("productId", productId);

                Bundle locResult = callProvider(am, token, attr, AUTHORITY_ICON_SIZE, "getIconLocation", bundle);
                int locFlags = extractIconLocation(locResult, packageName);
                System.out.println("LOCATION=" + locFlags);

                callProvider(am, token, attr, AUTHORITY_MAML, "changeLargeIcon", bundle);
                Bundle convResult = callProvider(am, token, attr, AUTHORITY_ICON_SIZE, "convertIconSize", bundle);
                boolean ok = convResult != null && convResult.getBoolean("conversionSucceeded", false);
                System.out.println("CONVERT_OK=" + ok);
            } else if ("restore".equals(command)) {
                bundle.putString("iconSize", "1x1");
                bundle.putBoolean("isDefault", true);
                bundle.putString("productId", "default");

                callProvider(am, token, attr, AUTHORITY_MAML, "changeLargeIcon", bundle);
                Bundle convResult = callProvider(am, token, attr, AUTHORITY_ICON_SIZE, "convertIconSize", bundle);
                boolean ok = convResult != null && convResult.getBoolean("conversionSucceeded", false);
                System.out.println("CONVERT_OK=" + ok);
            } else {
                System.err.println("Unknown command: " + command);
                System.exit(2);
                return;
            }
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static int extractIconLocation(Bundle bundle, String packageName) {
        if (bundle == null) {
            return -1;
        }
        try {
            Serializable raw = bundle.getSerializable("allIconLocation", Serializable.class);
            if (raw instanceof Map<?, ?> map) {
                Object value = map.get(packageName);
                if (value instanceof Number num) {
                    return num.intValue();
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static Bundle callProvider(
            Object am,
            IBinder token,
            AttributionSource attr,
            String authority,
            String method,
            Bundle extras
    ) throws Exception {
        Method getProvider = am.getClass().getMethod(
                "getContentProviderExternal",
                String.class,
                int.class,
                IBinder.class,
                String.class
        );
        Object holder = getProvider.invoke(am, authority, 0, token, "*cmd*");
        if (holder == null) {
            throw new IllegalStateException("ContentProvider holder is null for " + authority);
        }
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            Method callMethod = provider.getClass().getMethod(
                    "call",
                    AttributionSource.class,
                    String.class,
                    String.class,
                    String.class,
                    Bundle.class
            );
            return (Bundle) callMethod.invoke(provider, attr, authority, method, null, extras);
        } finally {
            try {
                am.getClass().getMethod(
                        "removeContentProviderExternalAsUser",
                        String.class,
                        IBinder.class,
                        int.class
                ).invoke(am, authority, token, 0);
            } catch (NoSuchMethodException ignored) {
                am.getClass().getMethod(
                        "removeContentProviderExternal",
                        String.class,
                        IBinder.class
                ).invoke(am, authority, token);
            }
        }
    }
}
