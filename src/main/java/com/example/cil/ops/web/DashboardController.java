package com.example.cil.ops.web;

import com.example.cil.ops.OpsService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import java.security.Principal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

/** Read-only operator dashboard. No action in it changes state. */
@Controller
public class DashboardController {
    private final OpsService ops;

    public DashboardController(OpsService ops) {
        this.ops = ops;
    }

    @ModelAttribute("viewer")
    public String viewer(Principal principal) {
        return principal == null ? "" : principal.getName();
    }

    @GetMapping("/")
    public String overview(Model model) {
        model.addAttribute("s", ops.summary());
        model.addAttribute("page", "overview");
        return "overview";
    }

    @GetMapping("/ops/records")
    public String record(@RequestParam(name = "q", required = false) String q, Model model) {
        model.addAttribute("q", q);
        model.addAttribute("page", "records");
        if (q != null && !q.isBlank()) {
            model.addAttribute("r", ops.history(q.trim()).orElse(null));
            model.addAttribute("searched", true);
        }
        return "record";
    }

    @GetMapping("/ops/problems")
    public String problems(Model model) {
        model.addAttribute("deadLetters", ops.deadLetters());
        model.addAttribute("ambiguous", ops.ambiguousMatches());
        model.addAttribute("rejected", ops.rejectedChanges());
        model.addAttribute("page", "problems");
        return "problems";
    }
}
