package com.zl.mjga.service;

import com.zl.mjga.dto.sign.SignInDto;
import com.zl.mjga.dto.sign.SignUpDto;
import com.zl.mjga.exception.BusinessException;
import com.zl.mjga.model.urp.ERole;
import com.zl.mjga.repository.UserRepository;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jooq.generated.api_gateway.tables.pojos.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
@RequiredArgsConstructor
public class SignService {

    private final UserRepository userRepository;

    private final PasswordEncoder passwordEncoder;

    private final UserRolePermissionService userRolePermissionService;

    public Long signIn(SignInDto signInDto) {
        User user = userRepository.fetchOneByUsername(signInDto.getUsername());
        // "用户不存在"与"密码错误"必须返回同一个结果：两者可区分就能用来枚举用户名
        if (!passwordMatches(signInDto, user)) {
            throw new BusinessException("invalid username or password");
        }
        // 先验证密码再判断启用状态，否则只要知道用户名就能探出"该账号已被禁用"
        if (!user.getEnable()) {
            throw new BusinessException("user disabled");
        }
        return user.getId();
    }

    /** 用户不存在时用于"空跑"一次同样代价的密码比对的哈希，避免用响应时间判断用户名是否存在 */
    private volatile String userNotFoundPasswordHash;

    private boolean passwordMatches(SignInDto signInDto, User user) {
        if (user == null) {
            String hash = userNotFoundPasswordHash;
            if (hash == null) {
                hash = userNotFoundPasswordHash = passwordEncoder.encode("user-not-found");
            }
            passwordEncoder.matches(signInDto.getPassword(), hash);
            return false;
        }
        return passwordEncoder.matches(signInDto.getPassword(), user.getPassword());
    }

    @Transactional(rollbackFor = Throwable.class)
    public void signUp(SignUpDto signUpDto) {
        if (userRolePermissionService.isUsernameDuplicate(signUpDto.getUsername())) {
            throw new BusinessException(
                    String.format("username %s already exist", signUpDto.getUsername()));
        }
        User user = new User();
        user.setUsername(signUpDto.getUsername());
        user.setPassword(passwordEncoder.encode(signUpDto.getPassword()));
        genAkSk(user);
        userRepository.insert(user);
        User insertUser = userRepository.fetchOneByUsername(signUpDto.getUsername());
        userRolePermissionService.bindRoleModuleToUser(insertUser.getId(), List.of(ERole.GENERAL));
    }

    private void genAkSk(User user) {
        SecureRandom secureRandom = new SecureRandom();
        byte[] bytes = new byte[20];
        secureRandom.nextBytes(bytes);
        String accessKey = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        user.setAccessKey(accessKey);
        bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        String secretKey = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        user.setSecretKey(secretKey);
    }
}
