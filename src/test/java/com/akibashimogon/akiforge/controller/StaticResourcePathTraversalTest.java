package com.akibashimogon.akiforge.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StaticResourcePathTraversalTest {

    private final StaticResourceController controller = new StaticResourceController();

    @Test
    void rejectsPlainAndEncodedPathTraversalWithoutReturningAResource() {
        ResponseEntity<Resource> plainTraversal = request(
                "demo", "/static/demo/../../application.yml");
        ResponseEntity<Resource> encodedTraversal = request(
                "demo", "/static/demo/%2e%2e/%2e%2e/application.yml");

        assertEquals(403, plainTraversal.getStatusCode().value());
        assertNull(plainTraversal.getBody());
        assertEquals(403, encodedTraversal.getStatusCode().value());
        assertNull(encodedTraversal.getBody());
    }

    @Test
    void rejectsInvalidDeployKey() {
        ResponseEntity<Resource> response = request(
                "demo%2f..", "/static/demo%2f../application.yml");

        assertEquals(400, response.getStatusCode().value());
        assertNull(response.getBody());
    }

    private ResponseEntity<Resource> request(String deployKey, String requestPath) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", requestPath);
        request.setRequestURI(requestPath);
        request.setAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE, requestPath);
        return controller.serveStaticResource(deployKey, request);
    }
}
