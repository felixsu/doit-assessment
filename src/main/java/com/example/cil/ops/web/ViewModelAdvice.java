package com.example.cil.ops.web;

import java.security.Principal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Values the shared page header needs on every server-rendered page. */
@ControllerAdvice(annotations = Controller.class)
public class ViewModelAdvice {
    private final boolean demoEnabled;

    public ViewModelAdvice(@Value("${cil.demo.enabled:true}") boolean demoEnabled) {
        this.demoEnabled = demoEnabled;
    }

    @ModelAttribute("viewer")
    public String viewer(Principal principal) {
        return principal == null ? "" : principal.getName();
    }

    /** Shows the Debugger link. The Debugger itself lives outside the operator view. */
    @ModelAttribute("demoEnabled")
    public boolean demoEnabled() {
        return demoEnabled;
    }
}
