package jhx.design.springboot.util;

import com.github.pagehelper.PageInfo;
import org.springframework.stereotype.Component;

/**
 * 分页页码窗口工具：只显示当前页前后各 2 页，避免总页数多时把所有页码铺满。
 *
 * 用法（Thymeleaf，@ 前缀表示从 Spring 容器取 Bean）：
 *   th:each="n : ${@pagerUtil.window(page)}"
 *   th:classappend="${n == page.pageNum} ? 'active' : ''"
 *
 * 规则：
 *   - 窗口 = [pageNum-2, pageNum+2]，与 [1, pages] 取交集；
 *   - 总页数 <= 5 时全部显示；
 *   - 窗口两端是否省略由 needLeftGap / needRightGap 判断，模板据此插入省略号。
 */
@Component("pagerUtil")
public class PagerUtil {

    /** 当前页前后各展示几页 */
    private static final int SPAN = 2;

    /** 返回需要显示的页码数组（升序、连续） */
    public int[] window(PageInfo<?> page) {
        if (page == null || page.getPages() <= 0) {
            return new int[0];
        }
        int total = page.getPages();
        int cur = Math.max(1, Math.min(page.getPageNum(), total));
        if (total <= SPAN * 2 + 1) {
            int[] all = new int[total];
            for (int i = 0; i < total; i++) {
                all[i] = i + 1;
            }
            return all;
        }
        int start = Math.max(1, cur - SPAN);
        int end = Math.min(total, cur + SPAN);
        // 靠边时补足到 2*SPAN+1 个，保证翻页时窗口不缩水
        if (start == 1) {
            end = Math.min(total, start + SPAN * 2);
        } else if (end == total) {
            start = Math.max(1, end - SPAN * 2);
        }
        int[] nums = new int[end - start + 1];
        for (int i = 0; i < nums.length; i++) {
            nums[i] = start + i;
        }
        return nums;
    }

    /** 左侧是否需要省略号（窗口没从第 1 页开始） */
    public boolean needLeftGap(PageInfo<?> page) {
        int[] w = window(page);
        return w.length > 0 && w[0] > 1;
    }

    /** 右侧是否需要省略号（窗口没到最后一页） */
    public boolean needRightGap(PageInfo<?> page) {
        int[] w = window(page);
        return w.length > 0 && w[w.length - 1] < page.getPages();
    }
}
