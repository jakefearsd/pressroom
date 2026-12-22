/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */

package com.wikantik.pressroom.business.jpa;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;

import javax.sql.DataSource;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.config.WebloggerConfig;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.spi.ClassTransformer;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.PersistenceUnitTransactionType;
import javax.naming.InitialContext;
import javax.naming.NamingException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import com.wikantik.pressroom.business.DatabaseProvider;


/**
 * Pressroom's one persistence unit, "PressroomPU": assembles its settings and
 * builds the EclipseLink {@code EntityManagerFactory} from them, or looks the
 * factory up in JNDI when the operator has configured that.
 *
 * <p>Runs once, at startup. {@link JPAPersistenceStrategy} holds the result.
 */
final class PressroomPersistenceUnit {

    private static final Logger log = LoggerFactory.getLogger(PressroomPersistenceUnit.class);

    private static final String PERSISTENCE_UNIT_NAME = "PressroomPU";

    private static final String PERSISTENCE_XML_RESOURCE = "META-INF/persistence.xml";

    private static final String ECLIPSELINK_PROVIDER_CLASS_NAME =
            "org.eclipse.persistence.jpa.PersistenceProvider";

    /** Configuration keys starting with one of these go to the JPA provider as they are. */
    private static final List<String> PROVIDER_KEY_PREFIXES =
            List.of("jakarta.persistence.", "openjpa.", "eclipselink.");

    private PressroomPersistenceUnit() {
    }

    /**
     * @param dbProvider where the database is and how to log in to it; unused when the factory comes from JNDI
     * @throws WebloggerException when the factory cannot be built or found
     */
    static EntityManagerFactory createFactory(DatabaseProvider dbProvider) throws WebloggerException {
        if ("jndi".equals(WebloggerConfig.getProperty("jpa.configurationType"))) {
            return lookUpFactory();
        }
        Properties properties = defaults();
        // After the defaults, so that an operator's own setting wins.
        addConfigured(properties);
        // Last: the database is the one Pressroom itself was given, whatever else is set.
        addDatabase(properties, dbProvider);
        try {
            ClassLoader classLoader = currentClassLoader();
            PersistenceXmlInfo persistenceXmlInfo = readPersistenceXmlInfo(classLoader);
            PersistenceUnitInfo unitInfo = new PressroomPersistenceUnitInfo(
                    persistenceXmlInfo.mappingFileNames(), persistenceXmlInfo.rootUrl(),
                    persistenceXmlInfo.schemaVersion(), classLoader);
            return new org.eclipse.persistence.jpa.PersistenceProvider()
                    .createContainerEntityManagerFactory(unitInfo, properties);
        } catch (Exception e) {
            log.error("ERROR: creating entity manager", e);
            throw new WebloggerException(e);
        }
    }

    @SuppressFBWarnings(
            value = "LDAP_INJECTION",
            justification = "The JNDI name is jpa.emf.jndi.name, operator configuration (pressroom.properties "
                    + "or PRESSROOM_* environment); no request reaches it.")
    private static EntityManagerFactory lookUpFactory() throws WebloggerException {
        String jndiName = "java:comp/env/" + WebloggerConfig.getProperty("jpa.emf.jndi.name");
        try {
            return (EntityManagerFactory) new InitialContext().lookup(jndiName);
        } catch (NamingException e) {
            throw new WebloggerException("Could not look up EntityManagerFactory in jndi at " + jndiName, e);
        }
    }

    /** What Pressroom needs of EclipseLink unless the operator says otherwise. */
    private static Properties defaults() {
        Properties properties = new Properties();

        // Default weaving off, set *before* the WebloggerConfig passthrough
        // below so an operator who explicitly sets eclipselink.weaving in
        // pressroom-custom.properties still wins (the loop overwrites this
        // entry if that key is present). EclipseLink's
        // createContainerEntityManagerFactoryImpl unconditionally calls
        // PersistenceUnitInfo.addTransformer(transformer) to register a
        // ClassTransformer for load-time weaving (verified by decompiling
        // EclipseLink 5.0.0 — there is no RESOURCE_LOCAL exemption).
        // PressroomPersistenceUnitInfo.addTransformer() below is a no-op
        // because there is no instrumentation agent to hand the
        // transformer to under Boot's embedded Tomcat (no -javaagent, no
        // load-time weaving hook) and static weaving as a build step is
        // out of scope here. Declaring eclipselink.weaving=false makes
        // that a deliberate, disclosed choice instead of a silent side
        // effect of a no-op transformer: EclipseLink falls back to
        // non-weaved change detection (calendar/deep-compare instead of
        // AttributeChangeTracking) and unfetched-attribute access goes
        // through plain getters instead of triggering indirection. No
        // entity in the 19 mapping files has a LAZY to-one mapping (only
        // LAZY one-to-many collections, which use IndirectList regardless
        // of weaving), so no correctness change results — only a
        // performance/change-tracking-strategy difference.
        properties.setProperty("eclipselink.weaving", "false");

        // The configured database password is plaintext; without this,
        // EclipseLink's default encryptor mistakes an even-length all-hex
        // password for one of its own encrypted ones and refuses to
        // deploy (EclipseLink-7360). See PlaintextPasswordEncryptor. Set
        // before the passthrough, like weaving, so an explicit
        // eclipselink.login.encryptor in pressroom-custom.properties wins.
        properties.setProperty(PersistenceUnitProperties.LOGIN_ENCRYPTOR,
                PlaintextPasswordEncryptor.class.getName());

        // Loaded rows are built without drawing a random UUID that the
        // stored id overwrites at once. See
        // MaterialisingInstantiationCustomizer.
        properties.setProperty(PersistenceUnitProperties.SESSION_CUSTOMIZER,
                MaterialisingInstantiationCustomizer.class.getName());
        return properties;
    }

    /** Adds every setting in Pressroom's configuration that is meant for the JPA provider. */
    private static void addConfigured(Properties properties) {
        Enumeration<Object> keys = WebloggerConfig.keys();
        while (keys.hasMoreElements()) {
            String key = (String) keys.nextElement();
            if (PROVIDER_KEY_PREFIXES.stream().anyMatch(key::startsWith)) {
                String value = WebloggerConfig.getProperty(key);
                log.info("{}: {}", key, WebloggerConfig.maskSecret(key, value));
                properties.setProperty(key, value);
            }
        }
    }

    private static void addDatabase(Properties properties, DatabaseProvider dbProvider) {
        if (dbProvider.getType() == DatabaseProvider.ConfigurationType.JNDI_NAME) {
            properties.setProperty("jakarta.persistence.nonJtaDataSource", dbProvider.getFullJndiName());
            return;
        }
        properties.setProperty("jakarta.persistence.jdbc.driver", dbProvider.getJdbcDriverClass());
        properties.setProperty("jakarta.persistence.jdbc.url", dbProvider.getJdbcConnectionURL());
        properties.setProperty("jakarta.persistence.jdbc.user", dbProvider.getJdbcUsername());
        properties.setProperty("jakarta.persistence.jdbc.password", dbProvider.getJdbcPassword());
    }

    /**
     * Build the EclipseLink {@code EntityManagerFactory} without going through
     * {@code Persistence.createEntityManagerFactory}'s classpath-scanning
     * discovery. That entry point asks EclipseLink's {@code
     * PersistenceUnitProcessor} to compute a "persistence unit root URL" from
     * the {@code META-INF/persistence.xml} resource URL, splitting on the
     * <em>last</em> {@code !/} and requiring the left half to end literally in
     * {@code .jar} or {@code .war}. A Spring Boot repackaged executable
     * archive nests {@code WEB-INF/classes/} as its own pseudo-archive
     * boundary, producing a second {@code !/} (e.g. {@code
     * jar:nested:/app.war/!WEB-INF/classes/!/META-INF/persistence.xml}), which
     * fails that check and throws {@code PersistenceUnitLoadingException} even
     * though the resource is perfectly readable. Calling {@code
     * PersistenceProvider.createContainerEntityManagerFactory} directly with a
     * hand-built {@link PersistenceUnitInfo} skips that URL parsing entirely,
     * so this path works identically under {@code java -jar}, {@code
     * spring-boot:run} (exploded classpath), and an external Tomcat.
     *
     * <p>The mapping-file list is parsed from the real {@code
     * META-INF/persistence.xml} at runtime (rather than duplicated as a
     * literal constant here) so that file stays the single source of truth;
     * it never drifts from what this method actually builds.
     *
     * <p>{@link PersistenceUnitInfo#getPersistenceUnitRootUrl()} is not left
     * {@code null}: EclipseLink 5.0.0's {@code
     * PersistenceUnitProcessor.buildPersistenceUnitName} unconditionally calls
     * {@code rootURL.toString()} on it (verified empirically — a null root
     * throws {@code NullPointerException} before any mapping file is even
     * read), so this derives a real, non-null root URL by stripping the
     * trailing {@code META-INF/persistence.xml} off the resource URL used to
     * read the file. Unlike EclipseLink's own discovery-path parsing, nothing
     * in the {@code createContainerEntityManagerFactory} path re-splits this
     * URL on {@code !/} or checks its suffix, so the same nested-archive URL
     * that breaks {@code Persistence.createEntityManagerFactory}'s discovery
     * works fine here purely as an opaque root anchor.
     */
    private static PersistenceXmlInfo readPersistenceXmlInfo(ClassLoader classLoader) throws WebloggerException {
        URL resource = classLoader.getResource(PERSISTENCE_XML_RESOURCE);
        if (resource == null) {
            throw new WebloggerException("Could not find " + PERSISTENCE_XML_RESOURCE + " on the classpath");
        }

        try (InputStream in = resource.openStream()) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            // Harden against XXE; persistence.xml is a trusted, packaged resource
            // but there is no reason to allow external entity resolution here.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(in);

            Element unit = findPersistenceUnit(doc);
            NodeList mappingFileNodes = unit.getElementsByTagNameNS("*", "mapping-file");
            List<String> mappingFileNames = new ArrayList<>();
            for (int i = 0; i < mappingFileNodes.getLength(); i++) {
                mappingFileNames.add(mappingFileNodes.item(i).getTextContent().trim());
            }
            if (mappingFileNames.isEmpty()) {
                throw new WebloggerException("No <mapping-file> entries found in the \""
                        + PERSISTENCE_UNIT_NAME + "\" persistence-unit of " + PERSISTENCE_XML_RESOURCE);
            }
            String schemaVersion = readSchemaVersion(doc);
            return new PersistenceXmlInfo(mappingFileNames, derivePersistenceUnitRootUrl(resource), schemaVersion);
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new WebloggerException("Could not parse " + PERSISTENCE_XML_RESOURCE, e);
        }
    }

    /**
     * Reads the {@code version} attribute off the root {@code <persistence>}
     * element (e.g. {@code "3.0"}), rather than hardcoding the value this
     * strategy happens to expect today, so {@code getPersistenceXMLSchemaVersion()}
     * stays truthful if persistence.xml is ever bumped to a newer schema
     * version. Falls back to {@code "3.0"} only if the attribute is somehow
     * missing or blank; the {@code version} attribute is mandatory per the
     * Jakarta Persistence XSD, so in practice this fallback is unreachable
     * for a persistence.xml that parses at all.
     */
    private static String readSchemaVersion(Document doc) {
        // Element.getAttribute() is specified to return "" rather than null
        // when the attribute is absent -- it never returns null -- so only
        // the blank case needs handling here.
        String version = doc.getDocumentElement().getAttribute("version");
        return version.isBlank() ? "3.0" : version;
    }

    /**
     * Derives the persistence-unit root URL by stripping the trailing
     * {@code META-INF/persistence.xml} off the resource URL. Used only as an
     * opaque, non-null anchor (see {@link #readPersistenceXmlInfo}); every
     * entity is reached through {@code getMappingFileNames()} instead of
     * being resolved relative to this root.
     */
    private static URL derivePersistenceUnitRootUrl(URL persistenceXmlUrl) throws WebloggerException {
        String urlString = persistenceXmlUrl.toString();
        if (!urlString.endsWith(PERSISTENCE_XML_RESOURCE)) {
            // Defensive fallback: some non-standard classloader returned a URL
            // that doesn't literally end in the resource path we asked for.
            // Returning the persistence.xml URL itself unmodified rather than
            // failing startup is safe specifically because this value is
            // never dereferenced as a real location — PressroomPersistenceUnitInfo
            // sets excludeUnlistedClasses() true, so EclipseLink never opens
            // this URL to scan for annotated classes; buildPersistenceUnitName
            // only ever calls toString() on it to build an internal cache key
            // (see readPersistenceXmlInfo). A
            // "wrong" root here is at worst a slightly odd-looking internal
            // name, never a runtime failure.
            return persistenceXmlUrl;
        }
        String rootUrlString = urlString.substring(0, urlString.length() - PERSISTENCE_XML_RESOURCE.length());
        try {
            return java.net.URI.create(rootUrlString).toURL();
        } catch (IllegalArgumentException | java.net.MalformedURLException e) {
            throw new WebloggerException("Could not derive a persistence-unit root URL from " + urlString, e);
        }
    }

    /**
     * Holds what {@link #readPersistenceXmlInfo} parses out of the real
     * {@code META-INF/persistence.xml}: the mapping-file list, the
     * persistence-unit root URL derived from the same resource lookup, and
     * the schema version declared on the root {@code <persistence>} element.
     */
    private record PersistenceXmlInfo(List<String> mappingFileNames, URL rootUrl, String schemaVersion) {
    }

    private static Element findPersistenceUnit(Document doc) throws WebloggerException {
        NodeList persistenceUnits = doc.getElementsByTagNameNS("*", "persistence-unit");
        for (int i = 0; i < persistenceUnits.getLength(); i++) {
            Element candidate = (Element) persistenceUnits.item(i);
            if (PERSISTENCE_UNIT_NAME.equals(candidate.getAttribute("name"))) {
                return candidate;
            }
        }
        throw new WebloggerException("No <persistence-unit name=\"" + PERSISTENCE_UNIT_NAME
                + "\"> found in " + PERSISTENCE_XML_RESOURCE);
    }

    @SuppressWarnings("PMD.UseProperClassLoader") // the context loader is tried first; this is the fallback
    private static ClassLoader currentClassLoader() {
        ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        return tccl != null ? tccl : PressroomPersistenceUnit.class.getClassLoader();
    }

    /**
     * Hand-built {@link PersistenceUnitInfo} standing in for what a Java EE
     * container would normally assemble from {@code META-INF/persistence.xml}.
     * The mapping-file list is the only thing that varies between instances;
     * everything else is a fixed fact about the "PressroomPU" unit.
     */
    private static final class PressroomPersistenceUnitInfo implements PersistenceUnitInfo {

        private final List<String> mappingFileNames;
        private final URL rootUrl;
        private final String schemaVersion;
        private final ClassLoader classLoader;

        PressroomPersistenceUnitInfo(List<String> mappingFileNames, URL rootUrl, String schemaVersion,
                ClassLoader classLoader) {
            this.mappingFileNames = mappingFileNames;
            this.rootUrl = rootUrl;
            this.schemaVersion = schemaVersion;
            this.classLoader = classLoader;
        }

        @Override
        public String getPersistenceUnitName() {
            return PERSISTENCE_UNIT_NAME;
        }

        @Override
        public String getPersistenceProviderClassName() {
            return ECLIPSELINK_PROVIDER_CLASS_NAME;
        }

        @Override
        public String getScopeAnnotationName() {
            return null;
        }

        @Override
        public List<String> getQualifierAnnotationNames() {
            return List.of();
        }

        // PersistenceUnitInfo.getTransactionType() is abstract and still returns
        // the spi enum, which JPA 3.2 marks for removal; the interface leaves no
        // other way to say RESOURCE_LOCAL, so this stays until the contract moves.
        @SuppressWarnings("removal")
        @Override
        public PersistenceUnitTransactionType getTransactionType() {
            return PersistenceUnitTransactionType.RESOURCE_LOCAL;
        }

        @Override
        public DataSource getJtaDataSource() {
            return null;
        }

        @Override
        public DataSource getNonJtaDataSource() {
            // Not RESOURCE_LOCAL JTA lookup: the JDBC/JNDI coordinates are
            // supplied via the standard jakarta.persistence.jdbc.*/
            // jakarta.persistence.nonJtaDataSource properties in the map
            // passed to createContainerEntityManagerFactory.
            return null;
        }

        @Override
        public List<String> getMappingFileNames() {
            return mappingFileNames;
        }

        @Override
        public List<URL> getJarFileUrls() {
            return List.of();
        }

        @Override
        public URL getPersistenceUnitRootUrl() {
            // Must not be null: EclipseLink's buildPersistenceUnitName calls
            // rootURL.toString() on it unconditionally (verified empirically).
            // Every Pressroom entity's mapping is metadata-complete in its
            // .orm.xml (see the <entity metadata-complete="true"> attribute)
            // and excludeUnlistedClasses() is true below, so this root is
            // never used to scan for annotated classes — it only needs to be
            // non-null, which sidesteps the nested-archive URL *parsing* that
            // breaks Persistence.createEntityManagerFactory's auto-discovery
            // under java -jar (see readPersistenceXmlInfo).
            return rootUrl;
        }

        @Override
        public List<String> getManagedClassNames() {
            return List.of();
        }

        @Override
        public boolean excludeUnlistedClasses() {
            // No <class> elements are declared in persistence.xml and no
            // annotation scanning of the persistence-root is needed; every
            // entity is metadata-complete in its .orm.xml and reached through
            // getMappingFileNames() instead.
            return true;
        }

        @Override
        public SharedCacheMode getSharedCacheMode() {
            return SharedCacheMode.UNSPECIFIED;
        }

        @Override
        public ValidationMode getValidationMode() {
            return ValidationMode.AUTO;
        }

        @Override
        public Properties getProperties() {
            // persistence.xml declares no <properties> block; all EclipseLink/
            // JDBC configuration flows through the map argument to
            // createContainerEntityManagerFactory.
            return new Properties();
        }

        @Override
        public String getPersistenceXMLSchemaVersion() {
            return schemaVersion;
        }

        @Override
        public ClassLoader getClassLoader() {
            return classLoader;
        }

        @Override
        public void addTransformer(ClassTransformer transformer) {
            // EclipseLink DOES call this: createContainerEntityManagerFactoryImpl
            // invokes getNewTempClassLoader() and then unconditionally calls
            // addTransformer(transformer) to register a ClassTransformer for
            // load-time weaving (verified by decompiling EclipseLink 5.0.0 —
            // there is no RESOURCE_LOCAL exemption in that path). This is a
            // deliberate no-op: under Boot's embedded Tomcat there is no
            // instrumentation agent to hand the transformer to (no
            // -javaagent, no LTW hook), so nothing could apply it anyway.
            // eclipselink.weaving=false is set explicitly on the properties
            // passed to createContainerEntityManagerFactory (see defaults())
            // so this is a disclosed, intentional "weaving off"
            // rather than a silent side effect of discarding the transformer
            // here. See that property's comment for the correctness argument
            // (no LAZY to-one mappings in any of the 19 orm.xml files).
        }

        @Override
        public ClassLoader getNewTempClassLoader() {
            // Invoked by EclipseLink as part of the same weaving handshake as
            // addTransformer() above (normally used to load classes into a
            // throwaway loader for weaving inspection without polluting the
            // real one). Since weaving is off and addTransformer() is a
            // no-op, no class is ever actually transformed through this
            // loader, so returning the live classloader instead of a fresh
            // child one is harmless here.
            return classLoader;
        }
    }
}
