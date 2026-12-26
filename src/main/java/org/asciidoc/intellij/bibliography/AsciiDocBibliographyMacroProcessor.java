package org.asciidoc.intellij.bibliography;

import org.asciidoctor.ast.StructuralNode;
import org.asciidoctor.extension.BlockMacroProcessor;
import org.asciidoctor.extension.Name;

import java.util.Map;

/**
 * Renders <code>bibliography::[]</code> in the preview as a list of all entries of the bibliography in APA style.
 * Each term is the citation as in the text and has the anchor the citations link to, each description is the entry.
 */
@Name("bibliography")
public class AsciiDocBibliographyMacroProcessor extends BlockMacroProcessor {

  @Override
  public StructuralNode process(StructuralNode parent, String target, Map<String, Object> attributes) {
    BibliographyRenderer renderer = PreviewBibliography.renderer(parent.getDocument().getAttribute(AsciiDocBibliography.DATABASE_ATTRIBUTE));
    if (renderer == null) {
      return createBlock(parent, "pass", "<p class=\"bibliography-missing\">Bibliography not found</p>");
    }
    StringBuilder html = new StringBuilder("<dl class=\"csl-bib-body\">\n");
    for (BibliographyRenderer.Entry entry : renderer.bibliography()) {
      html.append("<dt id=\"cite-").append(PreviewBibliography.escape(entry.id())).append("\">")
        .append(entry.citation()).append("</dt>\n")
        .append("<dd>").append(entry.reference()).append("</dd>\n");
    }
    html.append("</dl>");
    return createBlock(parent, "pass", html.toString());
  }
}
