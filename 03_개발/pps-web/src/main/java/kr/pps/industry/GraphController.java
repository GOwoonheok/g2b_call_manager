package kr.pps.industry;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Controller
public class GraphController {
    private final GraphService g;
    public GraphController(GraphService g) { this.g = g; }

    /** view=law(기본): 법령 포함구조(법률 ⊃ 시행령 ⊃ 시행규칙) · view=industry: 업종 포함(허용) 관계. */
    @GetMapping("/graph")
    String page(@RequestParam(defaultValue = "law") String view, @RequestParam(required = false) String q, @RequestParam(required = false) String base,
                @RequestParam(defaultValue = "true") boolean groups, @RequestParam(defaultValue = "1") int depth,
                @RequestParam(defaultValue = "true") boolean cls, @RequestParam(defaultValue = "true") boolean law, Model m) {
        boolean industry = view.equals("industry");
        m.addAttribute("view", industry ? "industry" : "law"); m.addAttribute("q", q == null ? "" : q);
        if (industry) {
            var f = g.find(q);
            m.addAttribute("depth", depth); m.addAttribute("cls", cls); m.addAttribute("law", law); m.addAttribute("center", f);
            if (q != null && !q.isBlank() && f == null) m.addAttribute("error", "'" + q + "' 에 맞는 업종이 없습니다.");
            if (f != null) m.addAttribute("rels", g.directRelations(String.valueOf(f.get("code4")).strip()));
            m.addAttribute("dataUrl", "/graph/data?view=industry&q=" + java.net.URLEncoder.encode(q == null ? "" : q, java.nio.charset.StandardCharsets.UTF_8) + "&depth=" + depth + "&cls=" + cls + "&law=" + law);
        } else {
            var tree = g.lawTree(q, groups);
            String b = base != null && !base.isBlank() ? base : (tree.isEmpty() ? "" : (String) tree.get(0).get("base"));
            m.addAttribute("tree", tree); m.addAttribute("base", b); m.addAttribute("groups", groups);
            m.addAttribute("dataUrl", "/graph/data?view=law&base=" + java.net.URLEncoder.encode(b, java.nio.charset.StandardCharsets.UTF_8));
        }
        return "graph";
    }

    @GetMapping(value = "/graph/data", produces = "application/json")
    @ResponseBody
    Map<String, Object> data(@RequestParam(defaultValue = "industry") String view, @RequestParam(required = false) String q, @RequestParam(required = false) String base,
                             @RequestParam(defaultValue = "1") int depth, @RequestParam(defaultValue = "true") boolean cls, @RequestParam(defaultValue = "true") boolean law) {
        if (view.equals("law")) return base == null || base.isBlank() ? Map.of("nodes", java.util.List.of(), "edges", java.util.List.of()) : g.lawGraph(base);
        var f = g.find(q);
        return f == null ? g.overview() : g.ego(String.valueOf(f.get("code4")).strip(), depth, cls, law);
    }
}
