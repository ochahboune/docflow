package io.docflow.engine.web;

import org.springframework.stereotype.Component;

import java.io.InputStream;

/** Serves the shipped {@code LICENCE.txt} content to Thymeleaf. Loaded
 *  lazily so the engine boots even if someone deletes the resource in
 *  a bad obfuscation pass. */
@Component("licenceText")
public class LicenceTextBean {

    private String cached;

    public String getText() {
        if (cached != null) return cached;
        try (InputStream in = getClass().getResourceAsStream("/LICENCE.txt")) {
            if (in == null) {
                cached = "LICENCE.txt introuvable.";
                return cached;
            }
            cached = new String(in.readAllBytes()).trim();
            return cached;
        } catch (Exception e) {
            cached = "LICENCE.txt illisible : " + e.getMessage();
            return cached;
        }
    }
}
