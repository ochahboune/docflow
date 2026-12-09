package io.docflow.app.ui;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.ModelAndView;

import java.util.LinkedHashMap;
import java.util.Map;

@Controller
@RequestMapping("/error")
public class CustomErrorController implements ErrorController {

    @RequestMapping(produces = MediaType.TEXT_HTML_VALUE)
    public ModelAndView handleHtmlError(HttpServletRequest request) {
        int status = resolveStatus(request);
        String path = resolvePath(request);
        HttpStatus httpStatus = HttpStatus.resolve(status) != null
            ? HttpStatus.resolve(status) : HttpStatus.INTERNAL_SERVER_ERROR;

        ModelAndView mav = new ModelAndView(status == 404 ? "error/404" : "error/500");
        mav.setStatus(httpStatus);
        mav.addObject("status", status);
        mav.addObject("path", path);
        return mav;
    }

    @RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> handleJsonError(HttpServletRequest request) {
        int status = resolveStatus(request);
        String path = resolvePath(request);
        HttpStatus httpStatus = HttpStatus.resolve(status) != null
            ? HttpStatus.resolve(status) : HttpStatus.INTERNAL_SERVER_ERROR;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("error", httpStatus.getReasonPhrase());
        body.put("path", path);
        return ResponseEntity.status(status).body(body);
    }

    private int resolveStatus(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        return code instanceof Integer i ? i : 500;
    }

    private String resolvePath(HttpServletRequest request) {
        Object path = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        return path instanceof String s ? s : "";
    }
}
