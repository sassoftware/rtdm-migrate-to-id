/*
Copyright © 2023, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.util;

import com.sas.rtdm2id.model.dto.rtdm.model.ClientIdRegisterBody;
import com.sas.rtdm2id.model.id.files.DecisionCodeFile;
import com.sas.rtdm2id.model.id.files.File;
import com.sas.rtdm2id.model.id.globals.GlobalVariable;
import com.sas.rtdm2id.model.id.rules.Rule;
import com.sas.rtdm2id.model.id.rules.RuleSet;
import com.sas.rtdm2id.model.id.segmentation.SegmentationTree;
import com.sas.rtdm2id.model.rtdm.ProcessNodeDataDO;

import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import static com.sas.rtdm2id.util.model.RTDM2IDConstants.SCALAR_CONSTANT;

@Component
public class ViyaApi {
    private static final String BEARER_START = "Bearer ";
    private static final String SEGMENTATION_TREE_MEDIA_TYPE =
            "application/vnd.sas.decision.segmentation.tree+json";

    private ViyaApi() {
    }

    public static URI createUri(String baseIp, String contextPath, String protocol) throws URISyntaxException {
        String protocolPrefix = "http://";
        if ("https".equalsIgnoreCase(protocol)){
            protocolPrefix = "https://";
        }
        String baseUrl = protocolPrefix + baseIp + contextPath;
        return new URI(baseUrl);
    }

    public static URI createUriWithParams(String baseIp, String contextPath, String parameter, String filter, String protocol) throws URISyntaxException {
        String protocolPrefix = "http://";
        if ("https".equalsIgnoreCase(protocol)){
            protocolPrefix = "https://";
        }
        String baseUrl = protocolPrefix + baseIp + contextPath;
        URI base = new URI(UriComponentsBuilder.fromUriString(baseUrl).toUriString());
        String filterExpression = "eq(" + parameter + "," + quoteFilterValue(filter) + ")";
        return UriComponentsBuilder.fromUri(base)
                .queryParam("filter", encodeQueryParam(filterExpression))
                .build(true).toUri();
    }

    /**
     * Quotes a value as a string literal in a SAS Viya filter expression. Embedded single quotes
     * are doubled, matching the string literal escaping used by SegmentationTreeConverter.
     */
    public static String quoteFilterValue(String value) {
        return "'" + String.valueOf(value).replace("'", "''") + "'";
    }

    /**
     * Percent-encodes a single query parameter value. Unlike {@link UriUtils#encodeQueryParam},
     * '+' is encoded as well so that the server does not decode it as a space.
     */
    public static String encodeQueryParam(String value) {
        return UriUtils.encodeQueryParam(String.valueOf(value), StandardCharsets.UTF_8).replace("+", "%2B");
    }

    public static HttpEntity<String> createGetAccessTokenHTTPEntity(String login, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", "Basic c2FzLmVjOg==");
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        String valor = "grant_type=password&username=" + URLEncoder.encode(login, StandardCharsets.UTF_8)
                + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
        return new HttpEntity<>(valor, headers);
    }

    public static HttpEntity<String> createDiagramHTTPEntity(String decision, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/vnd.sas.decision+json");
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(decision, headers);
    }

    public static HttpEntity<String> createFilesFilesHTTPEntity(String ds2code, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        // Without a charset RestTemplate writes the code as ISO-8859-1 (other characters become '?'), while the Files
        // service stores the bytes as sent and serves them as UTF-8, so accented text in the code came out corrupted
        headers.setContentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8));
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(ds2code, headers);
    }

    public static HttpEntity<File> createPatchFileRequestHTTPEntity(String name, String etag, String lastModified, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/vnd.sas.file+json");
        headers.setIfMatch(etag);
        headers.set(HttpHeaders.IF_UNMODIFIED_SINCE, lastModified);
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        File file = new File();
        file.setName(name);
        file.getProperties().put("outputType", SCALAR_CONSTANT);
        return new HttpEntity<>(file, headers);
    }

    public static HttpEntity<Void> createGetFilesFilesHTTPEntity(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "text/plain");
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(headers);
    }

    public static HttpEntity<Map<String, Object>> createGlobalVariables(GlobalVariable globalVariable, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", globalVariable.getName());
        request.put("dataType", globalVariable.getDataType());
        request.put("defaultValue", globalVariable.getDefaultValue());
        return new HttpEntity<>(request, headers);
    }

    public static HttpEntity<Map<String, Object>> createGlobalVariableRevision(GlobalVariable globalVariable, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        Map<String, Object> revision = new LinkedHashMap<>();
        revision.put("name", globalVariable.getName());
        revision.put("dataType", globalVariable.getDataType());
        revision.put("defaultValue", globalVariable.getDefaultValue());
        return new HttpEntity<>(revision, headers);
    }

    public static HttpEntity<File> createPutFilesFiles(String etag, String accessToken, ProcessNodeDataDO.Process process) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/vnd.sas.file+json");
        headers.setIfMatch(etag);
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        File file = new File();
        file.setName(process.getName());
        file.setDescription(process.getId());
        return new HttpEntity<>(file, headers);
    }

    public static HttpEntity<DecisionCodeFile> createDecisionCodeFiles(String location, String type, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        DecisionCodeFile decisionCodeFile = new DecisionCodeFile(location, type);
        return new HttpEntity<>(decisionCodeFile, headers);
    }

    public static HttpEntity<RuleSet> createRule(RuleSet ruleSet, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/vnd.sas.business.rule.set+json");
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(ruleSet, headers);
    }

    public static HttpEntity<Rule> createRuleWithAction(Rule rule, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/json");
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(rule, headers);
    }

    public static HttpEntity<RuleSet> createPutRule(RuleSet ruleSet, String accessToken, Date modifiedDate) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/vnd.sas.business.rule.set+json");
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        SimpleDateFormat sdf = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("GMT"));
        String format = sdf.format(modifiedDate);
        headers.set(HttpHeaders.IF_UNMODIFIED_SINCE, format);
        return new HttpEntity<>(ruleSet, headers);
    }

    public static HttpEntity<Rule> createRuleInsideRuleSet(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/vnd.sas.business.rule+json");
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        Rule rule = new Rule();
        return new HttpEntity<>(rule, headers);
    }

    public static HttpEntity<Object> createGetByNameForCodeFiles(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/vnd.sas.collection+json");
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(headers);
    }

    public static HttpEntity<Object> createGetSegmentationTrees(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.ACCEPT, "application/vnd.sas.collection+json");
        headers.set("Accept-Item", SEGMENTATION_TREE_MEDIA_TYPE);
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(headers);
    }

    public static HttpEntity<SegmentationTree> createSegmentationTree(SegmentationTree tree, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(SEGMENTATION_TREE_MEDIA_TYPE));
        headers.set(HttpHeaders.ACCEPT, SEGMENTATION_TREE_MEDIA_TYPE);
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(tree, headers);
    }

    public static HttpEntity<Object> createGetDecisionCollectionOrGlobalVariableRevision(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        return new HttpEntity<>(headers);
    }

    public static HttpEntity<String> activateGlobalVariable(String accessToken, String ifMatch, String globalVariableRevisionId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, BEARER_START + accessToken);
        headers.setIfMatch(ifMatch);
        headers.setContentType(MediaType.TEXT_PLAIN);
        return new HttpEntity<>(globalVariableRevisionId, headers);
    }

    public static HttpEntity<String> createGetRegistrationTokenHTTPEntity(String consulToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Consul-Token", consulToken);
        return new HttpEntity<>(headers);
    }

    public static HttpEntity<ClientIdRegisterBody> createRegisterNewClientIdHttpEntity(String registrationAccessToken, String clientId, String clientSecret) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(registrationAccessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);
        ClientIdRegisterBody body = ClientIdRegisterBody.builder()
                .clientId(clientId)
                .clientSecret(clientSecret)
                .scope(Collections.singletonList("openid"))
                .resourceIds("none")
                .authorities(Collections.singletonList("uaa.none"))
                .authorizedGrantTypes(Collections.singletonList("password"))
                .build();
        return new HttpEntity<>(body, headers);
    }
}
