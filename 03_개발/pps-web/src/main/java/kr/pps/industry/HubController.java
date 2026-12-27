package kr.pps.industry;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;
import java.util.Map;

/** G2B 업무지원 플랫폼: 아직 연결하지 않은 모듈(기관특화 AI 상담·지식 자료 관리)의 자리 안내. */
@Controller
public class HubController {
    private static final Map<String, Map<String, Object>> PAGES = Map.of(
            "consult", Map.of("title", "기관 상담 질문", "what", "상담사가 질문하면 등록된 기관 자료에서 근거를 찾아 쪽 단위 카드로 보여 주고, 그 쪽을 PDF 뷰어로 바로 엽니다.",
                    "features", List.of("질문 → 근거 카드(제목·위치·쪽·발췌)", "근거 쪽 PDF 뷰어·내려받기", "내부 자료 + 공개 자료 함께 검색", "민원 Q&A 답변 초안에 매뉴얼 근거 연결")),
            "manual", Map.of("title", "매뉴얼 찾기", "what", "등록된 매뉴얼·업무 자료를 목록에서 찾아 바로 뷰어로 엽니다.",
                    "features", List.of("자료 목록 검색", "공개 구분(내부·공개) 표시", "뷰어에서 바로 열기")),
            "docs", Map.of("title", "문서 관리 · 자료 등록", "what", "AI 상담이 쓰는 기관 자료를 올리고, 교체하고, 내립니다. 등록한 자료는 밤 시간에 자동 처리됩니다.",
                    "features", List.of("HWP·PDF·DOCX·엑셀 등록", "문서 목록·상세·교체·삭제", "공개 구분 설정", "급한 자료 바로 처리")),
            "search", Map.of("title", "검색 시험 · 작업 이력", "what", "AI가 자료를 제대로 찾는지 시험하고, 처리 작업의 진행과 결과를 확인합니다.",
                    "features", List.of("검색 시험(질문 → 찾은 근거)", "작업 이력·처리 흐름·로그", "처리 시간대 설정", "기관 설정")));

    static final java.util.Set<String> CONSULT = java.util.Set.of("AGENT", "AGENCY_ADMIN", "REVIEWER", "ADMIN");
    static final java.util.Set<String> DOCS = java.util.Set.of("AGENCY_ADMIN", "ADMIN");

    /** 평가공정성 점검(별도 서비스). 사이드바는 그대로 두고 본문 칸에 그 서비스의 화면을 같은 출처 프레임으로 보인다(프록시가 /app.html 등을 그 서비스로 보낸다). */
    @GetMapping("/fair")
    public String fair() { return "fair"; }

    @GetMapping("/hub/{key}")
    String page(@PathVariable String key, Model m) {
        if (!PAGES.containsKey(key)) return "redirect:/";
        m.addAttribute("key", key); m.addAttribute("p", PAGES.get(key));
        return "hub";
    }
}
