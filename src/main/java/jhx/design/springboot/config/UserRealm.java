package jhx.design.springboot.config;

import jhx.design.springboot.entity.User;
import jhx.design.springboot.mapper.UserMapper;
import jhx.design.springboot.util.ButtonPermissionCatalog;
import jhx.design.springboot.util.PasswordUtil;
import org.apache.shiro.authc.*;
import org.apache.shiro.authc.credential.AllowAllCredentialsMatcher;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.subject.PrincipalCollection;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Set;

public class UserRealm extends AuthorizingRealm {
    @Autowired
    private UserMapper userMapper;

    public UserRealm() {
        setCredentialsMatcher(new AllowAllCredentialsMatcher());
    }

    @Override
    protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
        SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
        Object principal = principals.getPrimaryPrincipal();
        if (principal instanceof User) {
            User user = (User) principal;
            if (user.isAdmin()) {
                info.addRole("admin");
            } else if (user.isTeacher()) {
                info.addRole("teacher");
            } else {
                info.addRole("student");
            }
            // 按钮级权限码：接口上用 @RequiresPermissions 校验，页面用同一套集合控制按钮显隐
            Set<String> perms = ButtonPermissionCatalog.permissionsForRole(user.getRole());
            for (String perm : perms) {
                info.addStringPermission(perm);
            }
        }
        return info;
    }

    @Override
    protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) throws AuthenticationException {
        UsernamePasswordToken upToken = (UsernamePasswordToken) token;
        String username = upToken.getUsername();
        User user = userMapper.findByUsername(username);
        if (user == null) {
            throw new UnknownAccountException("账号不存在");
        }
        String rawPassword = String.valueOf(upToken.getPassword());
        if (!PasswordUtil.matches(rawPassword, user.getPassword(), user.getSalt())) {
            throw new IncorrectCredentialsException("密码错误");
        }
        // 老 MD5 账号：校验通过后立刻升级为 BCrypt（懒迁移，不需要停机刷全库）
        if (PasswordUtil.needsUpgrade(user.getPassword())) {
            String upgraded = PasswordUtil.hash(rawPassword);
            userMapper.updatePassword(user.getId(), upgraded, "");
            user.setPassword(upgraded);
            user.setSalt("");
        }
        return new SimpleAuthenticationInfo(user, user.getPassword(), getName());
    }
}
