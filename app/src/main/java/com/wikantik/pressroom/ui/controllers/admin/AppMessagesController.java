package com.wikantik.pressroom.ui.controllers.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * The resolved {@code ApplicationResources} bundle as one JSON object, for the
 * React admin's {@code t()}: the base keys with the locale's overrides on top,
 * the base alone for a locale that has no file. The URL carries
 * {@code v=<application version>-<fingerprint(locale)>}, so the answer is cacheable
 * for a year and any change to the messages, released or not, changes the URL.
 * The endpoint ignores the value of {@code v}. Nothing here is per-user, so no login is needed.
 */
@Controller
@RequestMapping("/pressroom-ui")
public class AppMessagesController {

    private static final Map<Locale, String> FINGERPRINTS = new ConcurrentHashMap<>();

    private static final MediaType JSON_UTF8 = new MediaType("application", "json", StandardCharsets.UTF_8);

    /** The bundle for {@code locale} (a language tag, {@code zh_CN} also accepted). */
    @GetMapping("/app-messages.rol")
    @ResponseBody
    public ResponseEntity<Map<String, String>> messagesFor(
            @RequestParam(name = "locale", required = false, defaultValue = "") String locale,
            @RequestParam(name = "v", required = false, defaultValue = "") String version) {
        return ResponseEntity.ok().contentType(JSON_UTF8)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic())
                .body(merged(parseLocale(locale)));
    }

    /** The locale a {@code locale} request parameter names (a language tag, {@code zh_CN} also accepted). */
    static Locale parseLocale(String tag) {
        return Locale.forLanguageTag(tag.replace('_', '-'));
    }

    /**
     * The first 12 hex characters of the SHA-256 of the merged bundle for {@code locale}
     * (keys in sorted order, each as {@code key=value\n}, UTF-8). Computed once per locale:
     * the bundle cannot change in a running JVM.
     */
    static String fingerprint(Locale locale) {
        return FINGERPRINTS.computeIfAbsent(locale, AppMessagesController::digestOf);
    }

    private static String digestOf(Locale locale) {
        StringBuilder text = new StringBuilder();
        merged(locale).forEach((key, value) -> text.append(key).append('=').append(value).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every JVM provides SHA-256", e);
        }
    }

    /** The merged bundle for {@code locale}; no fallback to the JVM's own default locale. */
    ResponseEntity<Map<String, String>> messages(Locale locale) {
        return ResponseEntity.ok(merged(locale));
    }

    private static Map<String, String> merged(Locale locale) {
        ResourceBundle bundle = ResourceBundle.getBundle("ApplicationResources", locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        Map<String, String> all = new TreeMap<>();
        for (String key : bundle.keySet()) {
            all.put(key, bundle.getString(key));
        }
        return all;
    }
}
