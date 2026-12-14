package jhx.design.springboot.config;

import jhx.design.springboot.entity.User;
import jhx.design.springboot.mapper.UserMapper;
import jhx.design.springboot.util.MD5Util;
import org.apache.shiro.authc.*;
import org.apache.shiro.authc.credential.AllowAllCredentialsMatcher;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.subject.PrincipalCollection;
import org.springframework.beans.factory.annotation.Autowired;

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
        String inputMd5 = MD5Util.md5WithSalt(String.valueOf(upToken.getPassword()), user.getSalt());
        if (!inputMd5.equals(user.getPassword())) {
            throw new IncorrectCredentialsException("密码错误");
        }
        return new SimpleAuthenticationInfo(user, user.getPassword(), getName());
    }
}
