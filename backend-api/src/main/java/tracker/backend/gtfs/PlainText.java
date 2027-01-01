package tracker.backend.gtfs;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** Turns the HTML in Sofia's alerts into plain text, so that a page can show it without running anything in it. */
final class PlainText {

    private PlainText() {
    }

    /** One line per paragraph or list item. List items start with a bullet. */
    static String fromHtml(String html) {
        Element body = Jsoup.parse(html).body();
        body.select("script, style").remove();
        body.select("br").forEach(e -> e.before("\n"));
        body.select("p, div, li, ul, ol, tr, h1, h2, h3, h4, h5, h6").forEach(e -> e.before("\n").after("\n"));
        body.select("li").forEach(e -> e.prepend("• "));
        return body.wholeText()
                .replaceAll("[\\h\\u200B]+", " ")
                .replaceAll(" ?\\R\\s*", "\n")
                .replaceAll("•\\s+", "• ")
                .strip();
    }
}
