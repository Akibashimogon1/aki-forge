package com.akibashimogon.akiforge.eval;

import com.akibashimogon.akiforge.annotation.AuthCheck;
import com.akibashimogon.akiforge.common.BaseResponse;
import com.akibashimogon.akiforge.common.ResultUtils;
import com.akibashimogon.akiforge.constant.UserConstant;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/eval")
public class EvalController {

    @Resource
    private EvalRunner evalRunner;

    @PostMapping("/run")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Map<String, Object>> run() {
        return ResultUtils.success(evalRunner.runAll());
    }
}
