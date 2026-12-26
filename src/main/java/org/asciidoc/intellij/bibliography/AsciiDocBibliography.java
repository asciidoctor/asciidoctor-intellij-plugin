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
import org.asciidoc.intellij.psi.AsciiDocAttributeDeclaration;
import org.asciidoc.intellij.psi.AsciiDocInlineMacro;
import org.asciidoc.intellij.psi.AsciiDocUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Access to the bibliography that is configured for an AsciiDoc file, and to the identifiers in a
 * <code>cite:</code> macro.
 * <p>
 * The bibliography is the file named by the attribute <code>bibliography-database</code>. The rules of Asciidoctor and
 * Antora apply: the <code>antora.yml</code> of the component sets the attribute hard, and a page can't change it unless
 * the value ends with <code>@</code>. Otherwise the page sets it with an attribute entry, which applies from its position
 * on. In an Antora component, the file is relative to the component and the default is <code>bibliography.bib</code>.
 * Outside of Antora, the file is relative to the page, and there is no default.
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
  private static final Pattern REFERENCE = Pattern.compile("\\{([A-Za-z0-9_][A-Za-z0-9_-]*)}");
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
   * The attributes that the page sets before an offset, from the attribute entries of the file in their order (also
   * in the body). An unset attribute (<code>:name!:</code>) is removed. The values are not expanded.
   */
  static @NotNull Map<String, String> pageAttributes(@NotNull PsiFile file, int offset) {
    Map<String, String> result = new HashMap<>();
    for (AsciiDocAttributeDeclaration declaration : PsiTreeUtil.findChildrenOfType(file, AsciiDocAttributeDeclaration.class)) {
      if (declaration.getTextRange().getStartOffset() >= offset) {
        continue;
      }
      String name = declaration.getAttributeName().toLowerCase(Locale.ROOT);
      String value = declaration.getAttributeValue();
      if (value == null) {
        result.remove(name);
      } else {
        result.put(name, value.trim());
      }
    }
    return result;
  }

  /**
   * The bibliography file at an element, see the description of this class.
   *
   * @return the file, or null if no bibliography is configured or the file doesn't exist
   */
  public static @Nullable VirtualFile findFile(@NotNull PsiElement context) {
    PsiFile file = context.getContainingFile();
    if (file == null) {
      return null;
    }
    return findFile(file, context instanceof PsiFile ? Integer.MAX_VALUE : context.getTextRange().getStartOffset());
  }

  /**
   * The bibliography file at an offset of a file. The file may be the copy that the completion works on.
   *
   * @return the file, or null if no bibliography is configured or the file doesn't exist
   */
  public static @Nullable VirtualFile findFile(@NotNull PsiFile file, int offset) {
    PsiFile original = file.getOriginalFile();
    Project project = original.getProject();
    VirtualFile pageFile = original.getVirtualFile();
    VirtualFile moduleDir = AsciiDocUtil.findAntoraModuleDir(original);
    String database = hardAntoraValue(project, moduleDir, DATABASE_ATTRIBUTE);
    if (database == null) {
      Map<String, String> page = pageAttributes(file, offset);
      String fromPage = page.get(DATABASE_ATTRIBUTE);
      if (fromPage != null && pageFile != null) {
        fromPage = expand(fromPage, page, builtIns(pageFile.getPath()));
      }
      database = fromPage != null ? fromPage : softAntoraValue(project, moduleDir, DATABASE_ATTRIBUTE);
    }
    return resolveFile(moduleDir, pageFile == null ? null : pageFile.getParent(), database);
  }

  /**
   * The bibliography file for the value of <code>bibliography-database</code> that applies to a page.
   *
   * @param moduleDir the Antora module of the page, or null if the page is not in an Antora module
   * @param pageDir   the directory of the page, used if the page is not in an Antora module
   * @param database  the value that applies, or null if there is none
   * @return the file, or null if no bibliography is configured or the file doesn't exist
   */
  public static @Nullable VirtualFile resolveFile(@Nullable VirtualFile moduleDir, @Nullable VirtualFile pageDir, @Nullable String database) {
    String path = normalize(database);
    VirtualFile componentDir = componentDir(moduleDir);
    VirtualFile baseDir = componentDir != null ? componentDir : pageDir;
    if (componentDir != null && path == null) {
      path = DEFAULT_DATABASE;
    }
    if (path == null || baseDir == null) {
      return null;
    }
    VirtualFile file = isAbsolute(path)
      ? baseDir.getFileSystem().findFileByPath(path)
      : baseDir.findFileByRelativePath(path);
    return file != null && !file.isDirectory() ? file : null;
  }

  /**
   * The value of an attribute that the <code>antora.yml</code> of the component sets hard, as Antora passes it to
   * Asciidoctor. A page can't change it. Needs read access, as it reads the <code>antora.yml</code> via the PSI.
   *
   * @return null if the component doesn't set it, or sets it soft (with <code>@</code> at the end)
   */
  public static @Nullable String hardAntoraValue(@NotNull Project project, @Nullable VirtualFile moduleDir, @NotNull String name) {
    String raw = rawAntoraValue(project, moduleDir, name);
    return raw == null || raw.trim().endsWith("@") ? null : normalizeValue(raw);
  }

  /**
   * The value of an attribute that the <code>antora.yml</code> of the component sets soft (with <code>@</code> at the
   * end), which a page can override.
   *
   * @return null if the component doesn't set it, or sets it hard
   */
  public static @Nullable String softAntoraValue(@NotNull Project project, @Nullable VirtualFile moduleDir, @NotNull String name) {
    String raw = rawAntoraValue(project, moduleDir, name);
    return raw != null && raw.trim().endsWith("@") ? normalizeValue(raw) : null;
  }

  private static @Nullable String rawAntoraValue(Project project, @Nullable VirtualFile moduleDir, String name) {
    VirtualFile componentDir = componentDir(moduleDir);
    return componentDir == null ? null : readAntoraAttribute(project, componentDir, name);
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
    VirtualFile file = findFile(originalFile, offset);
    return file == null ? Collections.emptyList() : entries(file);
  }
}
