/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */

package com.wikantik.pressroom.ui.rendering.pagers;

import com.wikantik.pressroom.WebloggerException;
import java.util.List;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.wrapper.UserWrapper;
import com.wikantik.pressroom.util.DateUtil;


/**
 * Paging through a collection of users.
 */
public class UsersPager extends AbstractLetterPager<UserWrapper> {


    private final int sinceDays;

    public UsersPager(
            URLStrategy    strat,
            Weblogger      weblogger,
            String         baseUrl,
            String         locale,
            int            sinceDays,
            int            page,
            int            length) {
        
        super(strat, weblogger, baseUrl, null, page, length);
        this.sinceDays = sinceDays;

        // initialize the collection
        getItems();
    }
    
    
    public UsersPager(
            URLStrategy    strat,
            Weblogger      weblogger,
            String         baseUrl,
            String         letter,
            String         locale,
            int            sinceDays,
            int            page,
            int            length) {
        
        super(strat, weblogger, baseUrl, letter, page, length);
        this.sinceDays = sinceDays;

        // initialize the collection
        getItems();
    }
    
    
    @Override
    protected List<UserWrapper> fetchPage(int offset, int limit) throws WebloggerException {

        UserManager umgr = weblogger.getUserManager();

        List<User> rawUsers = letter == null
                ? umgr.getUsers(Boolean.TRUE, DateUtil.daysAgo(sinceDays), null, offset, limit)
                : umgr.getUsersByLetter(letter.charAt(0), offset, limit);

        return rawUsers.stream().map(UserWrapper::wrap).toList();
    }


    @Override
    protected String itemLabel() {
        return "user";
    }
    
    
    
}
