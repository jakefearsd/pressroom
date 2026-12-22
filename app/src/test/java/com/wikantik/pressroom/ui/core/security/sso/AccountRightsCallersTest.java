package com.wikantik.pressroom.ui.core.security.sso;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins every class that asks what an account may do, by {@code checkPermission} or by reading weblog
 * membership, each classified. Those answers are about the account and know nothing of a session limited
 * to a reader's rights ({@link SessionRights}), and {@code LimitedSessionSweepTest} sees only what the
 * interceptor refuses, not a gate inside a public handler, a servlet or a service.
 *
 * <p>A new caller fails here until it is classified:
 * <ul>
 *   <li>{@link Kind#GATE}: it allows or refuses something. It asks {@code SessionRights} itself, or its
 *       reason says why a limited session cannot gain by it.</li>
 *   <li>{@link Kind#DRAWS_ONLY}: it refuses nobody; it decides what a page shows or whom a mail reaches.
 *       It must <em>not</em> ask {@code SessionRights}, because rendered pages are cached per username.</li>
 * </ul>
 *
 * <p>Source scan over {@code app/src/main/java}, comments and javadoc stripped first, the same family as
 * {@code CallerKindConfinementTest}.
 */
class AccountRightsCallersTest {

    private enum Kind { GATE, DRAWS_ONLY }

    private record Caller(Kind kind, String reason) {
    }

    private static final String ASKS = "asks SessionRights";
    private static final String API = "API only: ApiSessionAuthFilter refuses a limited session first";

    private static final Map<String, Caller> CALLERS = Map.ofEntries(
            entry("ui/controllers/PressroomHandlerInterceptor", gate(ASKS)),
            entry("ui/rendering/servlets/WeblogEditors", gate(ASKS)),
            entry("ui/controllers/core/CommentsController", gate(ASKS)),
            entry("business/comments/CommentService",
                    gate("CommentsController sends a limited session to postAsReader; reply is the API's")),
            entry("business/CommentingAccounts", gate("asks for comment, which a limited session keeps")),
            entry("business/comments/DisplayNames",
                    gate("lets a member keep the name it has; a reader may set its own name too")),
            entry("business/sso/ReaderMerge", gate("refuses a merge because the account is a weblog's member")),
            entry("ui/controllers/core/AccountController",
                    gate("refuses deletion because the account is a member's or an administrator's")),
            entry("ui/controllers/AgentAccounts", gate(API)),
            entry("ui/controllers/ContributorRules", gate(API)),
            entry("ui/controllers/Memberships", gate(API)),
            entry("ui/controllers/TokenPins", gate(API)),
            entry("ui/controllers/WeblogCreationRules", gate(API)),
            entry("ui/restapi/AdminAccountGuard", gate(API)),
            entry("ui/restapi/v1/AdminApi", gate(API)),
            entry("ui/restapi/v1/MeCommentsApi", gate(API)),
            entry("ui/restapi/v1/MembersApi", gate(API)),
            entry("ui/restapi/v1/MetaApi", gate(API)),
            entry("ui/restapi/v1/TokensApi", gate(API)),
            entry("ui/restapi/v1/UserWeblogsApi", gate(API)),
            entry("ui/restapi/v1/WeblogReadApi", gate(API)),
            entry("ui/controllers/BaseController", drawsOnly("Main Menu link, site directory, the app's role label")),
            entry("ui/core/util/menu/MenuHelper", drawsOnly("which menu items a page lists")),
            entry("ui/rendering/model/MenuModel", drawsOnly("which menu a page shows")),
            entry("ui/rendering/model/SiteModel", drawsOnly("lists a user's blogs and a blog's users in a template")),
            entry("ui/rendering/model/UtilitiesModel", drawsOnly("Main Menu, edit and admin links")),
            entry("business/comments/MailCommentNotifier", drawsOnly("whom a held comment's mail reaches")),
            entry("util/MailUtil", drawsOnly("whom a pending entry's mail reaches")));

    /** Where the answers come from. */
    private static final Set<String> STORE = Set.of("business/UserManager", "business/WeblogManager",
            "business/jpa/JPAUserManagerImpl", "business/jpa/JPAWeblogManagerImpl");

    private static final Pattern ASKS_OF_THE_ACCOUNT = Pattern.compile(
            "(?:\\.|::)\\s*(?:checkPermission|getWeblogPermissions?|getUserWeblogs|getWeblogUsers|isOwner)\\b");
    private static final Pattern ASKS_OF_THE_SESSION = Pattern.compile("\\bSessionRights\\s*\\.\\s*currentIsLimited\\b");

    private static final Path MAIN = Path.of(System.getProperty("user.dir")).getParent()
            .resolve("app/src/main/java/com/wikantik/pressroom");
    private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    private static Caller gate(String reason) {
        return new Caller(Kind.GATE, reason);
    }

    private static Caller drawsOnly(String reason) {
        return new Caller(Kind.DRAWS_ONLY, reason);
    }

    @Test
    void everyClassThatAsksWhatAnAccountMayDoIsClassified() throws IOException {
        assertEquals(new TreeSet<>(CALLERS.keySet()), classesMatching(ASKS_OF_THE_ACCOUNT),
                "Classify a new caller as a gate or as drawing only (see this class's javadoc). A gate that a"
                        + " browser session can reach must also ask SessionRights.currentIsLimited().");
    }

    /** Exactly the gates that say so: one that stopped asking fails, and so does drawing code that starts. */
    @Test
    void theGatesThatClaimToAskAboutTheSessionDo() throws IOException {
        Set<String> claim = new TreeSet<>();
        CALLERS.forEach((name, caller) -> {
            if (caller.kind() == Kind.GATE && ASKS.equals(caller.reason())) {
                claim.add(name);
            }
        });
        assertEquals(claim, classesMatching(ASKS_OF_THE_SESSION));
    }

    /** The reason most gates rest on: nothing outside the API uses a class excused as the API's alone. */
    @Test
    void aGateExcusedAsTheApisIsUsedByNothingElse() throws IOException {
        Map<String, String> sources = sources();
        List<String> excused = CALLERS.entrySet().stream().filter(e -> API.equals(e.getValue().reason()))
                .map(Map.Entry::getKey).toList();
        Set<String> outside = new TreeSet<>();
        for (String name : excused) {
            Pattern use = Pattern.compile("\\b" + name.substring(name.lastIndexOf('/') + 1) + "\\s*(?:\\.|::)\\s*\\w+");
            sources.forEach((file, code) -> {
                if (!file.startsWith("ui/restapi/") && !excused.contains(file) && use.matcher(code).find()) {
                    outside.add(file + " uses " + name);
                }
            });
        }
        assertEquals(Set.of(), outside);
    }

    private static Set<String> classesMatching(Pattern pattern) throws IOException {
        Set<String> found = new TreeSet<>();
        sources().forEach((file, code) -> {
            if (!STORE.contains(file) && pattern.matcher(code).find()) {
                found.add(file);
            }
        });
        assertTrue(!found.isEmpty(), "the scan found nothing under " + MAIN);
        return found;
    }

    /** Path below the base package without {@code .java}, to the code with its comments blanked. */
    private static Map<String, String> sources() throws IOException {
        Map<String, String> sources = new TreeMap<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String name = MAIN.relativize(file).toString().replace('\\', '/');
                sources.put(name.substring(0, name.length() - ".java".length()),
                        COMMENT.matcher(Files.readString(file, StandardCharsets.UTF_8)).replaceAll(" "));
            }
        }
        return sources;
    }
}
