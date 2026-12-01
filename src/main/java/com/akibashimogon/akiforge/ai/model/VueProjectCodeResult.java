package com.akibashimogon.akiforge.ai.model;

import lombok.Data;

import java.util.List;

@Data
public class VueProjectCodeResult {

    private List<VueProjectFile> files;

    private String description;

    @Data
    public static class VueProjectFile {

        private String path;

        private String content;
    }
}
