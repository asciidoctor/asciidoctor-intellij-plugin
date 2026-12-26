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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Access to the bibliography that is configured for an AsciiDoc file, and to the identifiers in a
 * <code>cite:</code> macro.
 * <p>
 * The bibliography is the file named by the attribute <code>bibliography-database</code>. The attribute is set in the
 * header of the page, or in the <code>antora.yml</code> of the Antora component. The header has precedence.
 * In an Antora component, the file is relative to the component and the default is <code>bibliography.bib</code>.
 * Outside of Antora, the file is relative to the page, and there is no default.
 * The attribute <code>bibliography-page</code> is looked up in the same way.
 * <p>
 * The macro supports exactly one source: <code>cite:[&lt;id&gt;]</code> or
 * <code>cite:[&lt;id&gt;, &lt;locator&gt;=&lt;value&gt;]</code>.
 */
public final class AsciiDocBibliography {
  public static final String MACRO_NAME = "cite";
  public static final String DATABASE_ATTRIBUTE = "bibliography-database";
  public static final String PAGE_ATTRIBUTE = "bibliography-page";
  public static final String DEFAULT_DATABASE = "bibliography.bib";

  private static final String MACRO_PREFIX = MACRO_NAME + ":[";
  private static final Key<CachedEntries> KEY_ENTRIES = new Key<>("asciidoc-bibliography-entries");
  private static final Pattern HEADER_ATTRIBUTE = Pattern.compile("^:([A-Za-z0-9_][A-Za-z0-9_-]*):(?:\\s+(.*))?$");
  private static final Pattern REFERENCE = Pattern.compile("\\{([A-Za-z0-9_][A-Za-z0-9_-]*)}");
  private static final Pattern UNSET_ATTRIBUTE =
    Pattern.compile("^:(?:!([A-Za-z0-9_][A-Za-z0-9_-]*)|([A-Za-z0-9_][A-Za-z0-9_-]*)!):\\s*$");
  private static final Pattern ABSOLUTE_WINDOWS_PATH = Pattern.compile("^[A-Za-z]:/.*");
  private static final int MAX_REFERENCE_DEPTH = 10;

  private AsciiDocBibliography() {
  }

  private record CachedEntries(long stamp, List<BibTexEntry> entries) {
  }

  /**
   * The attributes of the file that Asciidoctor sets for a document: <code>docfile</code>, <code>docdir</code>,
   * <code>docname</code> and <code>docfilesuffix</code>.
   *
   * @param docfile the path of the file, with forward slashes
   */
  public static @NotNull Map<String, String> builtIns(@NotNull String docfile) {
    int slash = docfile.lastIndexOf('/');
    String dir = slash == -1 ? "" : docfile.substring(0, slash);
    String name = slash == -1 ? docfile : docfile.substring(slash + 1);
    int dot = name.lastIndexOf('.');
    Map<String, String> result = new HashMap<>();
    result.put("docfile", docfile);
    result.put("docdir", dir);
    result.put("docname", dot == -1 ? name : name.substring(0, dot));
    result.put("docfilesuffix", dot == -1 ? "" : name.substring(dot));
    return result;
  }

  /**
   * Expand the references to attributes ({@code {name}}) in the value of an attribute of the header of a page.
   * Unknown references are left as they are.
   *
   * @param header   the attributes of the header, not expanded
   * @param builtIns the attributes of the file, see {@link #builtIns(String)}
   */
  public static @NotNull String expand(@NotNull String value, @NotNull Map<String, String> header,
                                       @NotNull Map<String, String> builtIns) {
    return expand(value, header, builtIns, 0);
  }

  private static String expand(String value, Map<String, String> header, Map<String, String> builtIns, int depth) {
    if (depth >= MAX_REFERENCE_DEPTH || value.indexOf('{') == -1) {
      return value;
    }
    Matcher matcher = REFERENCE.matcher(value);
    StringBuilder result = new StringBuilder();
    while (matcher.find()) {
      String name = matcher.group(1);
      String replacement = builtIns.get(name);
      if (replacement == null && header.get(name) != null) {
        replacement = expand(header.get(name), header, builtIns, depth + 1);
      }
      matcher.appendReplacement(result, Matcher.quoteReplacement(replacement == null ? matcher.group() : replacement));
    }
    matcher.appendTail(result);
    return result.toString();
  }

  /**
   * Whether a path is absolute. Paths are written with forward slashes, also on Windows.
   */
  static boolean isAbsolute(@NotNull String path) {
    return path.startsWith("/") || ABSOLUTE_WINDOWS_PATH.matcher(path).matches();
  }

  /**
   * The attributes at the top of a page, before the first content. This includes the header of a page and
   * attribute entries that follow it, also separated by blank lines, as they apply to the whole page. This also
   * covers a partial without a title. Line comments are skipped. The scan stops at the first other line, for example
   * a section title or a paragraph. The values are not resolved, so a value like <code>{docfile}</code> is returned
   * as it is written.
   */
  public static @NotNull Map<String, String> headerAttributes(@NotNull CharSequence text) {
    Map<String, String> result = new HashMap<>();
    int length = text.length();
    int start = length > 0 && text.charAt(0) == '\uFEFF' ? 1 : 0;
    boolean titleSeen = false;
    // the author and the revision line may follow the title directly
    int linesAfterTitle = -1;
    while (start < length) {
      int end = start;
      while (end < length && text.charAt(end) != '\n') {
        end++;
      }
      int lineEnd = end > start && text.charAt(end - 1) == '\r' ? end - 1 : end;
      String line = text.subSequence(start, lineEnd).toString();
      start = end + 1;
      if (line.isBlank()) {
        linesAfterTitle = -1;
        continue;
      }
      if (line.startsWith("//") && !line.startsWith("////")) {
        continue;
      }
      Matcher matcher = HEADER_ATTRIBUTE.matcher(line);
      if (matcher.matches()) {
        result.put(matcher.group(1), matcher.group(2) == null ? "" : matcher.group(2).trim());
        linesAfterTitle = -1;
        continue;
      }
      Matcher unset = UNSET_ATTRIBUTE.matcher(line);
      if (unset.matches()) {
        result.remove(unset.group(1) != null ? unset.group(1) : unset.group(2));
        linesAfterTitle = -1;
        continue;
      }
      if (!titleSeen && line.startsWith("= ")) {
        titleSeen = true;
        linesAfterTitle = 0;
        continue;
      }
      if (linesAfterTitle >= 0 && linesAfterTitle < 2 && !line.startsWith("=")) {
        linesAfterTitle++;
        continue;
      }
      break;
    }
    return result;
  }

  /**
   * The bibliography file of the page of an element, see the description of this class.
   *
   * @return the file, or null if no bibliography is configured or the file doesn't exist
   */
  public static @Nullable VirtualFile findFile(@NotNull PsiElement context) {
    PsiFile file = context.getContainingFile();
    if (file == null) {
      return null;
    }
    PsiFile original = file.getOriginalFile();
    Map<String, String> header = headerAttributes(original.getViewProvider().getContents());
    VirtualFile pageFile = original.getVirtualFile();
    String database = header.get(DATABASE_ATTRIBUTE);
    if (database != null && pageFile != null) {
      database = expand(database, header, builtIns(pageFile.getPath()));
    }
    return findFile(context.getProject(), AsciiDocUtil.findAntoraModuleDir(context),
      pageFile == null ? null : pageFile.getParent(), database);
  }

  /**
   * The bibliography file of a page. Needs read access, as it reads the <code>antora.yml</code> via the PSI.
   *
   * @param moduleDir      the Antora module of the page, or null if the page is not in an Antora module
   * @param pageDir        the directory of the page, used if the page is not in an Antora module
   * @param headerDatabase the value of the attribute in the header of the page, or null
   * @return the file, or null if no bibliography is configured or the file doesn't exist
   */
  public static @Nullable VirtualFile findFile(@NotNull Project project, @Nullable VirtualFile moduleDir,
                                               @Nullable VirtualFile pageDir, @Nullable String headerDatabase) {
    String database = normalize(headerDatabase);
    VirtualFile componentDir = componentDir(moduleDir);
    VirtualFile baseDir = componentDir != null ? componentDir : pageDir;
    if (componentDir != null) {
      if (database == null) {
        database = normalize(readAntoraAttribute(project, componentDir, DATABASE_ATTRIBUTE));
      }
      if (database == null) {
        database = DEFAULT_DATABASE;
      }
    }
    if (database == null || baseDir == null) {
      return null;
    }
    VirtualFile file = isAbsolute(database)
      ? baseDir.getFileSystem().findFileByPath(database)
      : baseDir.findFileByRelativePath(database);
    return file != null && !file.isDirectory() ? file : null;
  }

  /**
   * The value of the attribute <code>bibliography-page</code> for a page: the header of the page has precedence over
   * the <code>antora.yml</code>. The value is a resource ID, or <code>{docfile}</code> for the page itself.
   * Needs read access, as it reads the <code>antora.yml</code> via the PSI.
   *
   * @return null if there is none
   */
  public static @Nullable String pageReference(@NotNull Project project, @Nullable VirtualFile moduleDir,
                                               @NotNull Map<String, String> header) {
    String page = normalizeValue(header.get(PAGE_ATTRIBUTE));
    VirtualFile componentDir = componentDir(moduleDir);
    if (page == null && componentDir != null) {
      page = normalizeValue(readAntoraAttribute(project, componentDir, PAGE_ATTRIBUTE));
    }
    return page;
  }

  private static @Nullable VirtualFile componentDir(@Nullable VirtualFile moduleDir) {
    if (moduleDir == null || moduleDir.getParent() == null || moduleDir.getParent().getParent() == null) {
      return null;
    }
    VirtualFile componentDir = moduleDir.getParent().getParent();
    return componentDir.findChild(AsciiDocUtil.ANTORA_YML) == null ? null : componentDir;
  }

  private static @Nullable String readAntoraAttribute(Project project, VirtualFile componentDir, String name) {
    VirtualFile descriptor = componentDir.findChild(AsciiDocUtil.ANTORA_YML);
    if (descriptor == null) {
      return null;
    }
    try {
      Map<String, Object> antora = AsciiDocWrapper.readAntoraYaml(project, descriptor);
      if (antora.get("asciidoc") instanceof Map<?, ?> asciidoc
        && asciidoc.get("attributes") instanceof Map<?, ?> attributes
        && attributes.get(name) instanceof String value) {
        return value;
      }
    } catch (YAMLException ignored) {
      // use the default
    }
    return null;
  }

  /**
   * A value as the Antora extension reads it: a trailing "@" marks a soft-set attribute and is not part of the value.
   */
  private static @Nullable String normalizeValue(@Nullable String value) {
    if (value == null) {
      return null;
    }
    String normalized = value.trim().replaceFirst("@$", "").trim();
    return normalized.isEmpty() ? null : normalized;
  }

  /**
   * A path as the Antora extension reads it: "./" at the start is optional.
   */
  private static @Nullable String normalize(@Nullable String path) {
    String value = normalizeValue(path);
    if (value == null) {
      return null;
    }
    String normalized = value.replaceFirst("^\\./", "");
    return normalized.isEmpty() ? null : normalized;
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
