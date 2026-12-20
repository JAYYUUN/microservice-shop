package shop.admin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

@SpringBootApplication
public class AdminApplication {
    public static void main(String[] args) {
        SpringApplication.run(AdminApplication.class, args);
    }
}

@Controller
class AdminHome {
    @GetMapping({"", "/"})
    String index() {
        return "redirect:/products";
    }

    @GetMapping("/login")
    String login() {
        return "login";
    }

    @GetMapping("/healthz")
    @ResponseBody
    String health() {
        return "ok";
    }
}
