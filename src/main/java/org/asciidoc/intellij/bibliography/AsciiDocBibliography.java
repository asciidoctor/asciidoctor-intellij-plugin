package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.asciidoc.intellij.AsciiDocWrapper;
import org.asciidoc.intellij.psi.AsciiDocInlineMacro;
import org.asciidoc.intellij.psi.AsciiDocUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Access to the bibliography that is configured for an AsciiDoc file, and to the identifiers in a
 * <code>cite:</code> macro.
 * <p>
 * The bibliography is configured in the <code>antora.yml</code> of the Antora component with the attribute
 * <code>bibliography-database</code>, relative to the component. The default is <code>bibliography.bib</code>.
 * The macro supports exactly one source: <code>cite:[&lt;id&gt;]</code> or
 * <code>cite:[&lt;id&gt;, &lt;locator&gt;=&lt;value&gt;]</code>.
 */
public final class AsciiDocBibliography {
  public static final String MACRO_NAME = "cite";
  public static final String DATABASE_ATTRIBUTE = "bibliography-database";
  public static final String DEFAULT_DATABASE = "bibliography.bib";

  private static final String MACRO_PREFIX = MACRO_NAME + ":[";
  private static final Key<CachedEntries> KEY_ENTRIES = new Key<>("asciidoc-bibliography-entries");

  private AsciiDocBibliography() {
  }

  private record CachedEntries(long stamp, List<BibTexEntry> entries) {
  }

  /**
   * The bibliography file of the Antora component of an element.
   *
   * @return the file, or null if the element is not in an Antora module or the file doesn't exist
   */
  public static @Nullable VirtualFile findFile(@NotNull PsiElement context) {
    VirtualFile moduleDir = AsciiDocUtil.findAntoraModuleDir(context);
    if (moduleDir == null) {
      return null;
    }
    return findFile(context.getProject(), moduleDir);
  }

  /**
   * The bibliography file of the Antora component of a module. Needs read access, as it reads the
   * <code>antora.yml</code> via the PSI.
   *
   * @return the file, or null if the file doesn't exist
   */
  public static @Nullable VirtualFile findFile(@NotNull Project project, @NotNull VirtualFile moduleDir) {
    if (moduleDir.getParent() == null || moduleDir.getParent().getParent() == null) {
      return null;
    }
    VirtualFile componentDir = moduleDir.getParent().getParent();
    VirtualFile descriptor = componentDir.findChild(AsciiDocUtil.ANTORA_YML);
    if (descriptor == null) {
      return null;
    }
    String database = readDatabase(project, descriptor);
    VirtualFile file = componentDir.findFileByRelativePath(database);
    return file != null && !file.isDirectory() ? file : null;
  }

  private static String readDatabase(Project project, VirtualFile descriptor) {
    try {
      Map<String, Object> antora = AsciiDocWrapper.readAntoraYaml(project, descriptor);
      if (antora.get("asciidoc") instanceof Map<?, ?> asciidoc
        && asciidoc.get("attributes") instanceof Map<?, ?> attributes
        && attributes.get(DATABASE_ATTRIBUTE) instanceof String value) {
        // like in the Antora extension: "@" marks a soft-set attribute, and "./" is optional
        String normalized = value.trim().replaceFirst("@$", "").replaceFirst("^\\./", "");
        if (!normalized.isEmpty()) {
          return normalized;
        }
      }
    } catch (YAMLException ignored) {
      // use the default
    }
    return DEFAULT_DATABASE;
  }

  /**
   * The entries of a bibliography file, including unsaved changes in the editor.
   */
  public static @NotNull List<BibTexEntry> entries(@NotNull VirtualFile file) {
    long stamp = stamp(file);
    CachedEntries cached = file.getUserData(KEY_ENTRIES);
    if (cached != null && cached.stamp() == stamp) {
      return cached.entries();
    }
    CharSequence text = text(file);
    if (text == null) {
      return Collections.emptyList();
    }
    List<BibTexEntry> entries = Collections.unmodifiableList(BibTexScanner.scan(text));
    file.putUserData(KEY_ENTRIES, new CachedEntries(stamp, entries));
    return entries;
  }

  /**
   * A value that changes when the content of the file changes, including unsaved changes in the editor.
   */
  public static long stamp(@NotNull VirtualFile file) {
    Document document = FileDocumentManager.getInstance().getCachedDocument(file);
    return document != null ? document.getModificationStamp() : file.getModificationStamp();
  }

  /**
   * The content of the file, including unsaved changes in the editor.
   *
   * @return null if the file can't be read
   */
  public static @Nullable CharSequence text(@NotNull VirtualFile file) {
    Document document = FileDocumentManager.getInstance().getCachedDocument(file);
    if (document != null) {
      return document.getImmutableCharSequence();
    }
    try {
      return VfsUtilCore.loadText(file);
    } catch (IOException e) {
      return null;
    }
  }

  public static @Nullable BibTexEntry find(@NotNull VirtualFile file, @NotNull String id) {
    for (BibTexEntry entry : entries(file)) {
      if (entry.id().equals(id)) {
        return entry;
      }
    }
    return null;
  }

  public static boolean isCite(@NotNull AsciiDocInlineMacro macro) {
    return MACRO_NAME.equals(macro.getMacroName()) && macro.getText().startsWith(MACRO_PREFIX);
  }

  /**
   * The range of the first attribute of a <code>cite:</code> macro, relative to the macro, including blanks.
   * Empty if the macro has no attributes.
   *
   * @return null if this is not a <code>cite:</code> macro without a target
   */
  private static @Nullable TextRange firstAttributeRange(@NotNull AsciiDocInlineMacro macro) {
    if (!isCite(macro)) {
      return null;
    }
    String text = macro.getText();
    int end = text.endsWith("]") ? text.length() - 1 : text.length();
    int start = MACRO_PREFIX.length();
    if (start > end) {
      return null;
    }
    int comma = text.indexOf(',', start);
    if (comma != -1 && comma < end) {
      end = comma;
    }
    return TextRange.create(start, end);
  }

  /**
   * The range of the identifier in a <code>cite:</code> macro, relative to the macro and without blanks.
   *
   * @return null if there is no identifier, for example if the first attribute is a named attribute
   */
  public static @Nullable TextRange idRange(@NotNull AsciiDocInlineMacro macro) {
    TextRange attribute = firstAttributeRange(macro);
    if (attribute == null) {
      return null;
    }
    String text = attribute.substring(macro.getText());
    if (text.indexOf('=') != -1) {
      return null;
    }
    int start = 0;
    int end = text.length();
    while (start < end && Character.isWhitespace(text.charAt(start))) {
      start++;
    }
    while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
      end--;
    }
    if (start == end) {
      return null;
    }
    return TextRange.create(attribute.getStartOffset() + start, attribute.getStartOffset() + end);
  }

  /**
   * Entries to suggest at an offset in a <code>cite:</code> macro.
   *
   * @param position     element at the offset, might be from a copy of the file as used by the completion
   * @param offset       offset of the caret
   * @param originalFile the file as opened in the editor, used to find the bibliography
   */
  public static @NotNull List<BibTexEntry> completionIds(@Nullable PsiElement position, int offset, @NotNull PsiFile originalFile) {
    AsciiDocInlineMacro macro = PsiTreeUtil.getParentOfType(position, AsciiDocInlineMacro.class, false);
    if (macro == null) {
      return Collections.emptyList();
    }
    TextRange attribute = firstAttributeRange(macro);
    if (attribute == null) {
      return Collections.emptyList();
    }
    int relative = offset - macro.getTextRange().getStartOffset();
    if (!attribute.containsOffset(relative) && relative != attribute.getEndOffset()) {
      return Collections.emptyList();
    }
    if (attribute.substring(macro.getText()).indexOf('=') != -1) {
      return Collections.emptyList();
    }
    VirtualFile file = findFile(originalFile);
    return file == null ? Collections.emptyList() : entries(file);
  }
}
