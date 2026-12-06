package com.innowise.orderservice.service;

import com.innowise.orderservice.client.UserClient;
import com.innowise.orderservice.config.CacheConfig;
import com.innowise.orderservice.dto.response.UserDto;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserLookupService {

    private final UserClient userClient;

    @Cacheable(cacheNames = CacheConfig.USERS_CACHE, key = "#userId", unless = "#result == null")
    public UserDto getById(Long userId) {
        return userClient.getUserById(userId);
    }
}
