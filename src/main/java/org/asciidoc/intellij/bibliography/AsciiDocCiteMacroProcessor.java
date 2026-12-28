package org.asciidoc.intellij.bibliography;

import org.asciidoctor.ast.Document;
import org.asciidoctor.ast.PhraseNode;
import org.asciidoctor.ast.StructuralNode;
import org.asciidoctor.extension.Format;
import org.asciidoctor.extension.FormatType;
import org.asciidoctor.extension.InlineMacroProcessor;
import org.asciidoctor.extension.Name;

import java.util.HashMap;
import java.util.Map;

/**
 * Renders <code>cite:[&lt;id&gt;]</code> in the preview as an arrow followed by the citation in APA style.
 * If the attribute <code>bibliography-page</code> is set, the citation is a link to the entry on that page.
 * Locators like <code>page=42</code> are not rendered, and the preview doesn't support groups of citations.
 */
@Name("cite")
@Format(FormatType.SHORT)
public class AsciiDocCiteMacroProcessor extends InlineMacroProcessor {
  private static final String ARROW = "↳";

  @Override
  public PhraseNode process(StructuralNode parent, String target, Map<String, Object> attributes) {
    String id = id(target, attributes);
    Document document = parent.getDocument();
    BibliographyRenderer renderer = PreviewBibliography.renderer(document.getAttribute(AsciiDocBibliography.DATABASE_ATTRIBUTE));
    String citation = renderer == null || id.isEmpty() ? null : renderer.citation(id);
    if (citation == null) {
      Map<String, Object> placeholder = new HashMap<>();
      placeholder.put("role", "cite-unknown");
      return createPhraseNode(parent, "quoted", ARROW + "[" + PreviewBibliography.escape(id) + "?]", placeholder,
        Map.of("type", ":unquoted"));
    }
    String text = ARROW + citation;
    String page = PreviewBibliography.page(document.getAttribute(AsciiDocBibliography.PAGE_ATTRIBUTE));
    if (page == null) {
      return createPhraseNode(parent, "quoted", text, new HashMap<>(), Map.of("type", ":unquoted"));
    }
    if (PreviewBibliography.isCurrentPage(page)) {
      // the bibliography is on this page
      Map<String, Object> local = new HashMap<>();
      local.put("refid", "cite-" + id);
      return createPhraseNode(parent, "anchor", text, local, Map.of("type", ":xref", "target", "#cite-" + id));
    }
    // like the target of an xref: the page as it is known in the output, which is resolved afterwards
    String path = page.endsWith(".adoc") ? page.substring(0, page.length() - ".adoc".length()) + ".html" : page;
    Map<String, Object> link = new HashMap<>();
    link.put("path", path);
    link.put("fragment", "cite-" + id);
    return createPhraseNode(parent, "anchor", text, link,
      Map.of("type", ":xref", "target", path + "#cite-" + id));
  }

  /**
   * The first positional attribute is the identifier, the following attributes are locators.
   */
  private static String id(String target, Map<String, Object> attributes) {
    Object first = attributes.get("1");
    if (first == null) {
      first = attributes.get("text");
    }
    if (first == null) {
      first = target;
    }
    String text = first == null ? "" : first.toString();
    int comma = text.indexOf(',');
    return (comma == -1 ? text : text.substring(0, comma)).trim();
  }
}
