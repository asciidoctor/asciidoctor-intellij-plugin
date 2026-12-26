package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import de.undercouch.citeproc.CSL;
import de.undercouch.citeproc.bibtex.BibTeXConverter;
import de.undercouch.citeproc.bibtex.BibTeXItemDataProvider;
import de.undercouch.citeproc.csl.CSLItemData;
import de.undercouch.citeproc.output.Citation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Renders citations and the bibliography of a BibTeX file as HTML in APA style with citeproc-java.
 * The style and the locale are not configurable. The preview is only an indication, and the Antora build
 * renders the final result.
 */
public final class BibliographyRenderer {
  private static final Logger LOG = Logger.getInstance(BibliographyRenderer.class);
  private static final String STYLE = "apa";
  private static final Key<Cached> KEY_RENDERER = new Key<>("asciidoc-bibliography-renderer");

  /**
   * An entry of the rendered bibliography.
   *
   * @param id        the citation key
   * @param citation  the citation as in the text, for example <code>(Newell, 1991)</code>
   * @param reference the entry as in the list of references
   */
  public record Entry(String id, String citation, String reference) {
  }

  private record Cached(long stamp, @Nullable BibliographyRenderer renderer) {
  }

  private final CSL csl;
  private final List<String> ids;
  private final Set<String> knownIds;

  private BibliographyRenderer(CSL csl, List<String> ids) {
    this.csl = csl;
    this.ids = ids;
    this.knownIds = new HashSet<>(ids);
  }

  /**
   * The renderer for a bibliography file, which is created again when the file changes.
   *
   * @return null if the file can't be read or parsed
   */
  public static @Nullable BibliographyRenderer forFile(@NotNull VirtualFile file) {
    long stamp = AsciiDocBibliography.stamp(file);
    Cached cached = file.getUserData(KEY_RENDERER);
    if (cached != null && cached.stamp() == stamp) {
      return cached.renderer();
    }
    CharSequence text = AsciiDocBibliography.text(file);
    BibliographyRenderer renderer = text == null ? null : create(text);
    file.putUserData(KEY_RENDERER, new Cached(stamp, renderer));
    return renderer;
  }

  /**
   * @return null if the BibTeX can't be parsed
   */
  public static @Nullable BibliographyRenderer create(@NotNull CharSequence bibtex) {
    try {
      BibTeXItemDataProvider provider = new BibTeXItemDataProvider();
      provider.addDatabase(new BibTeXConverter().loadDatabase(
        new ByteArrayInputStream(bibtex.toString().getBytes(StandardCharsets.UTF_8))));
      CSL csl = new CSL(provider, STYLE);
      csl.setOutputFormat("html");
      return new BibliographyRenderer(csl, Collections.unmodifiableList(new ArrayList<>(provider.getIds())));
    } catch (Exception | LinkageError e) {
      LOG.warn("unable to read the bibliography", e);
      return null;
    }
  }

  /**
   * The citation as in the text.
   *
   * @return null if there is no entry with this id
   */
  public synchronized @Nullable String citation(@NotNull String id) {
    if (!knownIds.contains(id)) {
      return null;
    }
    try {
      // the processor remembers citations, which changes later citations (for example "ibid."), so start over
      csl.reset();
      List<Citation> citations = csl.makeCitation(id);
      return citations.isEmpty() ? null : citations.get(citations.size() - 1).getText();
    } catch (RuntimeException e) {
      LOG.warn("unable to render the citation " + id, e);
      return null;
    }
  }

  /**
   * All entries in the order of the style.
   */
  public synchronized @NotNull List<Entry> bibliography() {
    if (ids.isEmpty()) {
      return List.of();
    }
    List<String> sortedIds = new ArrayList<>();
    String[] references;
    try {
      csl.reset();
      csl.registerCitationItems(ids);
      references = csl.makeBibliography().getEntries();
      for (CSLItemData item : csl.getRegisteredItems()) {
        sortedIds.add(item.getId());
      }
    } catch (RuntimeException e) {
      LOG.warn("unable to render the bibliography", e);
      return List.of();
    }
    List<Entry> result = new ArrayList<>();
    for (int i = 0; i < Math.min(sortedIds.size(), references.length); ++i) {
      String id = sortedIds.get(i);
      String citation = citation(id);
      result.add(new Entry(id, citation == null ? "" : citation, references[i]));
    }
    return List.copyOf(result);
  }
}
