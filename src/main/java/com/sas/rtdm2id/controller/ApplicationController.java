/*
Copyright © 2023, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.controller;

import com.sas.rtdm2id.model.dto.Meta;
import com.sas.rtdm2id.model.dto.Rtdm2IdResponse;
import com.sas.rtdm2id.model.dto.rtdm.model.ClientIdResponse;
import com.sas.rtdm2id.model.rtdm.Batch;
import com.sas.rtdm2id.service.ApplicationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// cross-origin access is configured via rtdm2id.cors.allowed-origins, see WebCorsConfiguration
@RestController
@RequestMapping("api/rtdm2id")
public class ApplicationController {
    private final ApplicationService applicationService;

    public ApplicationController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping(value = "create-diagram", consumes = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<Rtdm2IdResponse<String>> createDiagram(
            @RequestBody Batch xml,
            @RequestParam(value = "baseIp") String baseIp,
            @RequestParam(value = "login") String login,
            @RequestParam(value = "password") String password,
            @RequestParam(value = "parentFolderUri", defaultValue = "/folders/folders/@myFolder", required = false) String parentFolderUri,
            @RequestParam(value = "protocol", defaultValue = "http", required = false) String protocol,
            @RequestParam(value = "useCrossBranchLinks", defaultValue = "true", required = false) String useCrossBranchLinks,
            @RequestParam(value = "batchInputTable", required = false) String batchInputTable,
            @RequestParam(value = "casServer", required = false) String casServer) {
        return new ResponseEntity<>(new Rtdm2IdResponse<>(new Meta(0, "OK"), applicationService.createDiagram(baseIp, xml, login, password, protocol, parentFolderUri, useCrossBranchLinks,
                batchInputTable, casServer)), HttpStatus.CREATED);
    }

    /**
     * Restricts the inputs of an already migrated Decision to the columns of a batch input table, for when the table
     * did not exist at migration time.
     */
    @PostMapping("apply-batch-inputs")
    public ResponseEntity<Rtdm2IdResponse<String>> applyBatchInputs(
            @RequestParam(value = "baseIp") String baseIp,
            @RequestParam(value = "login") String login,
            @RequestParam(value = "password") String password,
            @RequestParam(value = "protocol", defaultValue = "http", required = false) String protocol,
            @RequestParam(value = "decisionName") String decisionName,
            @RequestParam(value = "batchInputTable") String batchInputTable,
            @RequestParam(value = "casServer", required = false) String casServer) {
        return new ResponseEntity<>(new Rtdm2IdResponse<>(new Meta(0, "OK"), applicationService.applyBatchInputs(baseIp, login, password, protocol,
                decisionName, batchInputTable, casServer)), HttpStatus.OK);
    }

    @PostMapping("register-client")
    public ResponseEntity<Rtdm2IdResponse<ClientIdResponse>> registerClient(
        @RequestParam(value = "baseIp", required = true) String baseIp,
        @RequestParam(value = "protocol", defaultValue = "http", required = false) String protocol,
        @RequestParam(value = "consulToken", required = true) String consulToken,
        @RequestParam(value = "clientId", required = true) String clientId,
        @RequestParam(value = "clientSecret", required = true) String clientSecret) {
        return new ResponseEntity<>(new Rtdm2IdResponse<>(new Meta(0, "OK"), applicationService.registerClient(baseIp, consulToken, clientId, clientSecret,protocol)),
                HttpStatus.CREATED);
    }

}
