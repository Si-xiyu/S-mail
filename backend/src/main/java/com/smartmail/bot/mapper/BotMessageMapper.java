package com.smartmail.bot.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartmail.bot.entity.BotMessage;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BotMessageMapper extends BaseMapper<BotMessage> {
}
