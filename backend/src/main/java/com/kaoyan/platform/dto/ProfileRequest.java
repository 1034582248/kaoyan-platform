package com.kaoyan.platform.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProfileRequest(
        @NotBlank(message = "昵称不能为空")
        @Size(max = 20, message = "昵称最长 20 位")
        String nickname) {
}
