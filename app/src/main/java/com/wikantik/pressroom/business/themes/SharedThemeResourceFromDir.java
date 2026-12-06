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

package com.wikantik.pressroom.business.themes;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.InputStream;
import java.io.Serializable;
import java.nio.file.Files;
import com.wikantik.pressroom.pojos.ThemeResource;


/**
 * A {@link ThemeResource} backed by a file in a theme directory, identified
 * by its path relative to that theme and ordered by it.
 *
 * <p>Created only by {@link SharedThemeFromDir} while it loads a theme. Its
 * stream is opened on each call and the caller closes it; the file existed
 * when the theme loaded, so a failure to open it is unchecked.
 */
// compareTo is used only by SharedThemeFromDir.getResources()'s
// Collections.sort(List<ThemeResource>) -- List sort calls compareTo
// exclusively, never equals/hashCode. Confirmed by
// `grep -rn "TreeSet\|TreeMap\|SortedSet\|\.sort(\|Collections.sort"
// app/src/main/java | grep -i theme`: no TreeSet/TreeMap/SortedSet/HashSet of
// ThemeResource exists anywhere in app/src/main/java, so equals/hashCode on
// this class is never consulted.
@SuppressWarnings("PMD.OverrideBothEqualsAndHashCodeOnComparable")
@SuppressFBWarnings(
        value = "EQ_COMPARETO_USE_OBJECT_EQUALS",
        justification = "compareTo is consulted only by Collections.sort(List<ThemeResource>) in "
                + "SharedThemeFromDir.getResources -- List sort uses compareTo exclusively, never "
                + "equals/hashCode. No TreeSet/TreeMap/HashSet of ThemeResource exists anywhere in "
                + "app/src/main/java (grepped). Adding equals/hashCode here would add API surface "
                + "nothing reads.")
public class SharedThemeResourceFromDir
        implements ThemeResource, Serializable {

    private static final long serialVersionUID = 1L;

    // the physical java.io.File backing this resource
    private final File resourceFile;
    
    // the relative path of the resource within the theme
    private final String relativePath;
    
    
    public SharedThemeResourceFromDir(String path, File file) {
        relativePath = path;
        resourceFile = file;
    }
    
    
    /**
     * @see java.lang.Comparable#compareTo(java.lang.Object)
     */
    @Override
    public int compareTo(ThemeResource other) {
        return getPath().compareTo(other.getPath());
    }
    
    
    public ThemeResource[] getChildren() {
        return new ThemeResource[0];
    }
    
    
    @Override
    public String getName() {
        return resourceFile.getName();
    }
    
    @Override
    public String getPath() {
        return relativePath;
    }
    
    @Override
    public long getLastModified() {
        return resourceFile.lastModified();
    }
    
    @Override
    public long getLength() {
        return resourceFile.length();
    }
    
    @Override
    public boolean isDirectory() {
        return resourceFile.isDirectory();
    }
    
    public boolean isFile() {
        return resourceFile.isFile();
    }
    
    @Override
    public InputStream getInputStream() {
        try {
            return Files.newInputStream(resourceFile.toPath());
        } catch (java.io.IOException ex) {
            // should never happen: the resource was found when the theme loaded
            throw new java.io.UncheckedIOException("Error constructing input stream", ex);
        }
    }
    
}
